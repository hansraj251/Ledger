-- Online Party: enforce current net interest limit at approval time.
-- Run this entire script in Supabase SQL Editor.

CREATE OR REPLACE FUNCTION public.respond_online_party_request(p_request_id uuid, p_approve boolean, p_response_note text DEFAULT NULL::text)
 RETURNS uuid
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
DECLARE
    v_actor uuid := auth.uid();
    v_connection_id uuid;
    v_connection public.online_party_connections%ROWTYPE;
    v_request public.online_party_requests%ROWTYPE;
    v_approval_id uuid;
    v_record_id uuid;
    v_amount numeric;
    v_rate numeric;
    v_date_ms bigint;
    v_type text;
    v_note text;
    v_transaction_id uuid;
    v_principal numeric;
    v_settled numeric;
    v_new_amount numeric;
    v_interest_position record;
    v_interest_direction text;
    v_max_interest numeric;
    v_existing_interest public.online_party_interest_entries%ROWTYPE;
    v_new_interest_amount numeric;
    v_new_interest_type text;
    v_old_interest_direction text;
BEGIN
    IF v_actor IS NULL THEN
        RAISE EXCEPTION 'Authentication required' USING ERRCODE = '28000';
    END IF;

    IF p_request_id IS NULL OR p_approve IS NULL
       OR (p_response_note IS NOT NULL AND length(p_response_note) > 2000) THEN
        RAISE EXCEPTION 'Invalid response parameters' USING ERRCODE = '22023';
    END IF;

    SELECT r.connection_id
      INTO v_connection_id
      FROM public.online_party_requests AS r
     WHERE r.id = p_request_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Online Party request not found' USING ERRCODE = 'P0002';
    END IF;

    SELECT c.*
      INTO v_connection
      FROM public.online_party_connections AS c
     WHERE c.id = v_connection_id
       AND c.status = 'accepted'
       AND v_actor IN (c.inviter_user_id, c.invitee_user_id)
     FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Accepted Online Party connection not found'
            USING ERRCODE = '42501';
    END IF;

    SELECT r.*
      INTO v_request
      FROM public.online_party_requests AS r
     WHERE r.id = p_request_id
       AND r.connection_id = v_connection_id
     FOR UPDATE;

    IF v_request.status <> 'pending' THEN
        RAISE EXCEPTION 'This request is no longer pending'
            USING ERRCODE = '55000';
    END IF;

    IF v_request.requester_id = v_actor THEN
        RAISE EXCEPTION 'The requester cannot approve their own request'
            USING ERRCODE = '42501';
    END IF;

    SELECT a.id
      INTO v_approval_id
      FROM public.online_party_request_approvals AS a
     WHERE a.request_id = v_request.id
       AND a.connection_id = v_connection_id
       AND a.revision = v_request.revision
       AND a.approver_id = v_actor
       AND a.approval_status = 'pending'
     FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'No pending approval exists for this account'
            USING ERRCODE = '42501';
    END IF;

    IF NOT p_approve THEN
        UPDATE public.online_party_request_approvals
           SET approval_status = 'rejected',
               responded_at = now(),
               rejection_note = nullif(btrim(coalesce(p_response_note, '')), '')
         WHERE id = v_approval_id;

        UPDATE public.online_party_requests
           SET status = 'rejected',
               rejection_reason = nullif(btrim(coalesce(p_response_note, '')), ''),
               updated_at = now(),
               resolved_at = now()
         WHERE id = v_request.id;

        RETURN v_request.id;
    END IF;

    -- Revalidate and finalize against current canonical state while the
    -- connection row is locked. Pending requests never alter ledger balances.
    CASE v_request.request_type

    WHEN 'transaction_add' THEN
        v_amount := (v_request.proposed_data->>'amount')::numeric;
        v_type := v_request.proposed_data->>'type_from_creator';
        v_rate := coalesce((v_request.proposed_data->>'annual_interest_rate')::numeric, 0);
        v_date_ms := (v_request.proposed_data->>'transaction_date_ms')::bigint;
        v_note := coalesce(v_request.proposed_data->>'note', '');

        INSERT INTO public.online_party_transactions (
            connection_id, created_by, amount, type_from_creator,
            annual_interest_rate, transaction_date_ms, note, source_request_id
        )
        VALUES (
            v_connection_id, v_request.requester_id, v_amount, v_type,
            v_rate, v_date_ms, v_note, v_request.id
        )
        RETURNING id INTO v_record_id;

    WHEN 'transaction_edit' THEN
        SELECT t.amount
          INTO v_new_amount
          FROM public.online_party_transactions AS t
         WHERE t.id = v_request.target_record_id
           AND t.connection_id = v_connection_id
           AND t.record_status = 'active'
         FOR UPDATE;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Target transaction is no longer active'
                USING ERRCODE = 'P0002';
        END IF;

        v_new_amount := CASE
            WHEN v_request.proposed_data ? 'amount'
                THEN (v_request.proposed_data->>'amount')::numeric
            ELSE v_new_amount
        END;

        SELECT coalesce(sum(s.amount), 0)
          INTO v_settled
          FROM public.online_party_settlements AS s
         WHERE s.transaction_id = v_request.target_record_id
           AND s.connection_id = v_connection_id
           AND s.record_status = 'active';

        IF v_settled > v_new_amount THEN
            RAISE EXCEPTION 'Edited principal cannot be lower than active settlements'
                USING ERRCODE = '23514';
        END IF;

        UPDATE public.online_party_transactions
           SET amount = CASE WHEN v_request.proposed_data ? 'amount'
                             THEN (v_request.proposed_data->>'amount')::numeric ELSE amount END,
               type_from_creator = CASE WHEN v_request.proposed_data ? 'type_from_creator'
                             THEN v_request.proposed_data->>'type_from_creator' ELSE type_from_creator END,
               annual_interest_rate = CASE WHEN v_request.proposed_data ? 'annual_interest_rate'
                             THEN (v_request.proposed_data->>'annual_interest_rate')::numeric ELSE annual_interest_rate END,
               transaction_date_ms = CASE WHEN v_request.proposed_data ? 'transaction_date_ms'
                             THEN (v_request.proposed_data->>'transaction_date_ms')::bigint ELSE transaction_date_ms END,
               note = CASE WHEN v_request.proposed_data ? 'note'
                             THEN v_request.proposed_data->>'note' ELSE note END,
               updated_at = now()
         WHERE id = v_request.target_record_id
           AND connection_id = v_connection_id;

        v_record_id := v_request.target_record_id;

    WHEN 'transaction_delete' THEN
        PERFORM 1
          FROM public.online_party_transactions AS t
         WHERE t.id = v_request.target_record_id
           AND t.connection_id = v_connection_id
           AND t.record_status = 'active'
         FOR UPDATE;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Target transaction is no longer active'
                USING ERRCODE = 'P0002';
        END IF;

        IF EXISTS (
            SELECT 1
              FROM public.online_party_settlements AS s
             WHERE s.transaction_id = v_request.target_record_id
               AND s.connection_id = v_connection_id
               AND s.record_status = 'active'
        ) THEN
            RAISE EXCEPTION 'Delete active settlements before deleting this transaction'
                USING ERRCODE = '23514';
        END IF;

        UPDATE public.online_party_transactions
           SET record_status = 'deleted',
               deleted_at = now(),
               deleted_by = v_actor,
               updated_at = now()
         WHERE id = v_request.target_record_id
           AND connection_id = v_connection_id;

        v_record_id := v_request.target_record_id;

    WHEN 'interest_add' THEN
        v_amount := (v_request.proposed_data->>'amount')::numeric;
        v_type := v_request.proposed_data->>'type_from_creator';
        v_date_ms := (v_request.proposed_data->>'transaction_date_ms')::bigint;
        v_note := coalesce(v_request.proposed_data->>'note', '');

        -- Recalculate the approver's current net interest position while the
        -- connection row is locked. Pending requests are intentionally excluded.
        SELECT p.*
          INTO v_interest_position
          FROM public.get_online_party_interest_position(
              v_connection_id,
              (extract(epoch FROM now()) * 1000)::bigint
          ) AS p;

        -- The proposed type is from the requester's perspective. Convert it
        -- to the approver's perspective before selecting the applicable limit.
        v_interest_direction := CASE
            WHEN v_request.requester_id = v_actor THEN v_type
            WHEN v_type = 'GAVE' THEN 'GOT'
            ELSE 'GAVE'
        END;

        IF v_interest_direction = 'GOT' THEN
            v_max_interest := v_interest_position.remaining_receivable;
        ELSE
            v_max_interest := v_interest_position.remaining_payable;
        END IF;

        v_max_interest := round(coalesce(v_max_interest, 0), 2);

        IF v_amount > v_max_interest THEN
            RAISE EXCEPTION
                'Interest amount exceeds the remaining available balance. Maximum allowed: %',
                v_max_interest
                USING ERRCODE = '23514';
        END IF;

        INSERT INTO public.online_party_interest_entries (
            connection_id, created_by, amount, type_from_creator,
            transaction_date_ms, note, source_request_id
        )
        VALUES (
            v_connection_id, v_request.requester_id, v_amount, v_type,
            v_date_ms, v_note, v_request.id
        )
        RETURNING id INTO v_record_id;

    WHEN 'interest_edit' THEN
        SELECT i.*
          INTO v_existing_interest
          FROM public.online_party_interest_entries AS i
         WHERE i.id = v_request.target_record_id
           AND i.connection_id = v_connection_id
           AND i.record_status = 'active'
         FOR UPDATE;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Target interest entry is no longer active'
                USING ERRCODE = 'P0002';
        END IF;

        -- Get the current position, then add back the entry being edited so
        -- its old amount does not consume the limit a second time.
        SELECT p.*
          INTO v_interest_position
          FROM public.get_online_party_interest_position(
              v_connection_id,
              (extract(epoch FROM now()) * 1000)::bigint
          ) AS p;

        v_old_interest_direction := CASE
            WHEN v_existing_interest.created_by = v_actor
                THEN v_existing_interest.type_from_creator
            WHEN v_existing_interest.type_from_creator = 'GAVE'
                THEN 'GOT'
            ELSE 'GAVE'
        END;

        IF v_old_interest_direction = 'GOT' THEN
            v_interest_position.remaining_receivable :=
                v_interest_position.remaining_receivable + v_existing_interest.amount;
        ELSE
            v_interest_position.remaining_payable :=
                v_interest_position.remaining_payable + v_existing_interest.amount;
        END IF;

        v_new_interest_amount := coalesce(
            (v_request.proposed_data->>'amount')::numeric,
            v_existing_interest.amount
        );

        v_new_interest_type := coalesce(
            v_request.proposed_data->>'type_from_creator',
            v_existing_interest.type_from_creator
        );

        v_interest_direction := CASE
            WHEN v_existing_interest.created_by = v_actor
                THEN v_new_interest_type
            WHEN v_new_interest_type = 'GAVE'
                THEN 'GOT'
            ELSE 'GAVE'
        END;

        IF v_interest_direction = 'GOT' THEN
            v_max_interest := v_interest_position.remaining_receivable;
        ELSE
            v_max_interest := v_interest_position.remaining_payable;
        END IF;

        v_max_interest := round(coalesce(v_max_interest, 0), 2);

        IF v_new_interest_amount > v_max_interest THEN
            RAISE EXCEPTION
                'Edited interest amount exceeds the remaining available balance. Maximum allowed: %',
                v_max_interest
                USING ERRCODE = '23514';
        END IF;

        UPDATE public.online_party_interest_entries
           SET amount = CASE WHEN v_request.proposed_data ? 'amount'
                             THEN (v_request.proposed_data->>'amount')::numeric ELSE amount END,
               type_from_creator = CASE WHEN v_request.proposed_data ? 'type_from_creator'
                             THEN v_request.proposed_data->>'type_from_creator' ELSE type_from_creator END,
               transaction_date_ms = CASE WHEN v_request.proposed_data ? 'transaction_date_ms'
                             THEN (v_request.proposed_data->>'transaction_date_ms')::bigint ELSE transaction_date_ms END,
               note = CASE WHEN v_request.proposed_data ? 'note'
                             THEN v_request.proposed_data->>'note' ELSE note END,
               updated_at = now()
         WHERE id = v_request.target_record_id
           AND connection_id = v_connection_id
           AND record_status = 'active';

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Target interest entry is no longer active'
                USING ERRCODE = 'P0002';
        END IF;

        v_record_id := v_request.target_record_id;

    WHEN 'interest_delete' THEN
        UPDATE public.online_party_interest_entries
           SET record_status = 'deleted',
               deleted_at = now(),
               deleted_by = v_actor,
               updated_at = now()
         WHERE id = v_request.target_record_id
           AND connection_id = v_connection_id
           AND record_status = 'active';

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Target interest entry is no longer active'
                USING ERRCODE = 'P0002';
        END IF;

        v_record_id := v_request.target_record_id;

    WHEN 'settlement_add' THEN
        v_transaction_id := (v_request.proposed_data->>'transaction_id')::uuid;
        v_amount := (v_request.proposed_data->>'amount')::numeric;
        v_date_ms := (v_request.proposed_data->>'settlement_date_ms')::bigint;
        v_note := coalesce(v_request.proposed_data->>'note', '');

        SELECT t.amount
          INTO v_principal
          FROM public.online_party_transactions AS t
         WHERE t.id = v_transaction_id
           AND t.connection_id = v_connection_id
           AND t.record_status = 'active'
         FOR UPDATE;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Settlement transaction is no longer active'
                USING ERRCODE = 'P0002';
        END IF;

        SELECT coalesce(sum(s.amount), 0)
          INTO v_settled
          FROM public.online_party_settlements AS s
         WHERE s.transaction_id = v_transaction_id
           AND s.connection_id = v_connection_id
           AND s.record_status = 'active';

        IF v_settled + v_amount > v_principal THEN
            RAISE EXCEPTION 'Settlement amount exceeds the outstanding principal'
                USING ERRCODE = '23514';
        END IF;

        INSERT INTO public.online_party_settlements (
            connection_id, transaction_id, created_by, amount,
            settlement_date_ms, note, source_request_id
        )
        VALUES (
            v_connection_id, v_transaction_id, v_request.requester_id,
            v_amount, v_date_ms, v_note, v_request.id
        )
        RETURNING id INTO v_record_id;

    WHEN 'settlement_edit' THEN
        SELECT s.transaction_id
          INTO v_transaction_id
          FROM public.online_party_settlements AS s
         WHERE s.id = v_request.target_record_id
           AND s.connection_id = v_connection_id
           AND s.record_status = 'active'
         FOR UPDATE;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Target settlement is no longer active'
                USING ERRCODE = 'P0002';
        END IF;

        SELECT t.amount
          INTO v_principal
          FROM public.online_party_transactions AS t
         WHERE t.id = v_transaction_id
           AND t.connection_id = v_connection_id
           AND t.record_status = 'active'
         FOR UPDATE;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Settlement parent transaction is no longer active'
                USING ERRCODE = 'P0002';
        END IF;

        v_amount := coalesce(
            (v_request.proposed_data->>'amount')::numeric,
            (SELECT s.amount FROM public.online_party_settlements s
              WHERE s.id = v_request.target_record_id)
        );

        SELECT coalesce(sum(s.amount), 0)
          INTO v_settled
          FROM public.online_party_settlements AS s
         WHERE s.transaction_id = v_transaction_id
           AND s.connection_id = v_connection_id
           AND s.record_status = 'active'
           AND s.id <> v_request.target_record_id;

        IF v_settled + v_amount > v_principal THEN
            RAISE EXCEPTION 'Edited settlement exceeds the outstanding principal'
                USING ERRCODE = '23514';
        END IF;

        UPDATE public.online_party_settlements
           SET amount = CASE WHEN v_request.proposed_data ? 'amount'
                             THEN (v_request.proposed_data->>'amount')::numeric ELSE amount END,
               settlement_date_ms = CASE WHEN v_request.proposed_data ? 'settlement_date_ms'
                             THEN (v_request.proposed_data->>'settlement_date_ms')::bigint ELSE settlement_date_ms END,
               note = CASE WHEN v_request.proposed_data ? 'note'
                             THEN v_request.proposed_data->>'note' ELSE note END,
               updated_at = now()
         WHERE id = v_request.target_record_id
           AND connection_id = v_connection_id;

        v_record_id := v_request.target_record_id;

    WHEN 'settlement_delete' THEN
        UPDATE public.online_party_settlements
           SET record_status = 'deleted',
               deleted_at = now(),
               deleted_by = v_actor,
               updated_at = now()
         WHERE id = v_request.target_record_id
           AND connection_id = v_connection_id
           AND record_status = 'active';

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Target settlement is no longer active'
                USING ERRCODE = 'P0002';
        END IF;

        v_record_id := v_request.target_record_id;

    ELSE
        RAISE EXCEPTION 'Unsupported request type during finalization'
            USING ERRCODE = '22023';
    END CASE;

    UPDATE public.online_party_request_approvals
       SET approval_status = 'approved',
           responded_at = now(),
           rejection_note = nullif(btrim(coalesce(p_response_note, '')), '')
     WHERE id = v_approval_id;

    UPDATE public.online_party_requests
       SET status = 'approved',
           resulting_record_id = v_record_id,
           updated_at = now(),
           resolved_at = now()
     WHERE id = v_request.id;

    RETURN v_request.id;
END;
$function$

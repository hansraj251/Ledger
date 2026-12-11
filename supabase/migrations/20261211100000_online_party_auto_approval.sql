-- Online Party per-user, per-connection Auto Approval.
-- Reuses the existing request finalisation CASE through one internal function.

ALTER TABLE public.online_party_requests
    ADD COLUMN IF NOT EXISTS auto_approved boolean NOT NULL DEFAULT false;

CREATE TABLE IF NOT EXISTS public.online_party_auto_approval_settings (
    connection_id uuid NOT NULL REFERENCES public.online_party_connections(id) ON DELETE CASCADE,
    user_id uuid NOT NULL,
    enabled boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (connection_id, user_id)
);

ALTER TABLE public.online_party_auto_approval_settings ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS online_party_auto_approval_settings_member_select
    ON public.online_party_auto_approval_settings;
CREATE POLICY online_party_auto_approval_settings_member_select
ON public.online_party_auto_approval_settings
FOR SELECT TO authenticated
USING (
    user_id = (SELECT auth.uid())
    AND EXISTS (
        SELECT 1 FROM public.online_party_connections c
        WHERE c.id = connection_id AND c.status = 'accepted'
          AND (c.inviter_user_id = (SELECT auth.uid()) OR c.invitee_user_id = (SELECT auth.uid()))
    )
);

CREATE OR REPLACE FUNCTION public.get_online_party_auto_approval(p_connection_id uuid)
RETURNS boolean
LANGUAGE plpgsql SECURITY DEFINER SET search_path TO ''
AS $$
DECLARE v_actor uuid := auth.uid(); v_enabled boolean;
BEGIN
    IF v_actor IS NULL THEN RAISE EXCEPTION 'Authentication required' USING ERRCODE='28000'; END IF;
    IF NOT EXISTS (
        SELECT 1 FROM public.online_party_connections c
        WHERE c.id=p_connection_id AND c.status='accepted'
          AND v_actor IN (c.inviter_user_id,c.invitee_user_id)
    ) THEN RAISE EXCEPTION 'Accepted Online Party connection not found' USING ERRCODE='42501'; END IF;
    SELECT s.enabled INTO v_enabled
    FROM public.online_party_auto_approval_settings s
    WHERE s.connection_id=p_connection_id AND s.user_id=v_actor;
    RETURN coalesce(v_enabled,false);
END;
$$;

CREATE OR REPLACE FUNCTION public.set_online_party_auto_approval(p_connection_id uuid, p_enabled boolean)
RETURNS boolean
LANGUAGE plpgsql SECURITY DEFINER SET search_path TO ''
AS $$
DECLARE v_actor uuid := auth.uid();
BEGIN
    IF v_actor IS NULL THEN RAISE EXCEPTION 'Authentication required' USING ERRCODE='28000'; END IF;
    IF p_connection_id IS NULL OR p_enabled IS NULL THEN RAISE EXCEPTION 'Invalid parameters' USING ERRCODE='22023'; END IF;
    PERFORM 1 FROM public.online_party_connections c
    WHERE c.id=p_connection_id AND c.status='accepted'
      AND v_actor IN (c.inviter_user_id,c.invitee_user_id)
    FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Accepted Online Party connection not found' USING ERRCODE='42501'; END IF;
    INSERT INTO public.online_party_auto_approval_settings(connection_id,user_id,enabled,updated_at)
    VALUES(p_connection_id,v_actor,p_enabled,now())
    ON CONFLICT(connection_id,user_id)
    DO UPDATE SET enabled=EXCLUDED.enabled, updated_at=now();
    RETURN p_enabled;
END;
$$;

CREATE OR REPLACE FUNCTION public.finalize_online_party_request_internal(
    p_request_id uuid,
    p_actor_id uuid,
    p_approve boolean,
    p_auto_approval boolean,
    p_response_note text DEFAULT NULL
)
RETURNS uuid
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
    v_actor uuid := p_actor_id;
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
BEGIN
    IF v_actor IS NULL THEN
        RAISE EXCEPTION 'Authentication required' USING ERRCODE = '28000';
    END IF;

    IF p_request_id IS NULL OR p_approve IS NULL OR p_auto_approval IS NULL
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

    IF p_auto_approval AND v_request.requester_id <> v_actor THEN
        RAISE EXCEPTION 'Auto approval can only finalize the authenticated requester own change'
            USING ERRCODE = '42501';
    ELSIF NOT p_auto_approval AND v_request.requester_id = v_actor THEN
        RAISE EXCEPTION 'The requester cannot approve their own request'
            USING ERRCODE = '42501';
    END IF;

    SELECT a.id
      INTO v_approval_id
      FROM public.online_party_request_approvals AS a
     WHERE a.request_id = v_request.id
       AND a.connection_id = v_connection_id
       AND a.revision = v_request.revision
       AND a.approver_id = CASE
            WHEN p_auto_approval THEN
                CASE WHEN v_actor = v_connection.inviter_user_id
                     THEN v_connection.invitee_user_id ELSE v_connection.inviter_user_id END
            ELSE v_actor
       END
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
           rejection_note = CASE WHEN p_auto_approval THEN 'AUTO_APPROVED_BY_REQUESTER' ELSE nullif(btrim(coalesce(p_response_note, '')), '') END
     WHERE id = v_approval_id;

    UPDATE public.online_party_requests
       SET status = 'approved',
           auto_approved = p_auto_approval,
           resulting_record_id = v_record_id,
           updated_at = now(),
           resolved_at = now()
     WHERE id = v_request.id;

    RETURN v_request.id;
END;
$function$;
CREATE OR REPLACE FUNCTION public.respond_online_party_request(
    p_request_id uuid,
    p_approve boolean,
    p_response_note text DEFAULT NULL
)
RETURNS uuid
LANGUAGE plpgsql SECURITY DEFINER SET search_path TO ''
AS $$
BEGIN
    IF p_approve IS NULL THEN
        RAISE EXCEPTION 'Invalid response parameters' USING ERRCODE='22023';
    END IF;
    RETURN public.finalize_online_party_request_internal(
        p_request_id, auth.uid(), p_approve, false, p_response_note
    );
END;
$$;

REVOKE ALL ON FUNCTION public.finalize_online_party_request_internal(uuid,uuid,boolean,boolean,text) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.finalize_online_party_request_internal(uuid,uuid,boolean,boolean,text) TO service_role;

CREATE OR REPLACE FUNCTION public.submit_online_party_request(
    p_connection_id uuid,
    p_request_type text,
    p_target_record_id uuid,
    p_proposed_data jsonb,
    p_idempotency_key text
)
RETURNS uuid
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
    v_actor uuid := auth.uid();
    v_connection public.online_party_connections%ROWTYPE;
    v_counterparty uuid;
    v_target_kind text;
    v_request_id uuid;
    v_existing public.online_party_requests%ROWTYPE;
    v_amount numeric;
    v_rate numeric;
    v_date_ms bigint;
    v_transaction_id uuid;
    v_note text;
    v_target_amount numeric;
    v_existing_settlements numeric;
BEGIN
    IF v_actor IS NULL THEN
        RAISE EXCEPTION 'Authentication required' USING ERRCODE = '28000';
    END IF;

    IF p_connection_id IS NULL
       OR p_request_type IS NULL
       OR p_proposed_data IS NULL
       OR jsonb_typeof(p_proposed_data) <> 'object'
       OR p_idempotency_key IS NULL
       OR length(btrim(p_idempotency_key)) = 0
       OR length(p_idempotency_key) > 200 THEN
        RAISE EXCEPTION 'Invalid request parameters' USING ERRCODE = '22023';
    END IF;

    SELECT c.*
      INTO v_connection
      FROM public.online_party_connections AS c
     WHERE c.id = p_connection_id
       AND c.status = 'accepted'
       AND v_actor IN (c.inviter_user_id, c.invitee_user_id)
     FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Accepted Online Party connection not found'
            USING ERRCODE = '42501';
    END IF;

    v_counterparty := CASE
        WHEN v_actor = v_connection.inviter_user_id
            THEN v_connection.invitee_user_id
        ELSE v_connection.inviter_user_id
    END;

    -- Idempotent retry: same key and same payload returns the original request.
    SELECT r.*
      INTO v_existing
      FROM public.online_party_requests AS r
     WHERE r.requester_id = v_actor
       AND r.idempotency_key = p_idempotency_key;

    IF FOUND THEN
        IF v_existing.connection_id = p_connection_id
           AND v_existing.request_type = p_request_type
           AND v_existing.target_record_id IS NOT DISTINCT FROM p_target_record_id
           AND v_existing.proposed_data = p_proposed_data THEN
            RETURN v_existing.id;
        END IF;

        RAISE EXCEPTION 'Idempotency key was already used for a different request'
            USING ERRCODE = '23505';
    END IF;

    IF p_request_type NOT IN (
        'transaction_add', 'transaction_edit', 'transaction_delete',
        'interest_add', 'interest_edit', 'interest_delete',
        'settlement_add', 'settlement_edit', 'settlement_delete'
    ) THEN
        RAISE EXCEPTION 'Unsupported Online Party request type'
            USING ERRCODE = '22023';
    END IF;

    IF p_request_type LIKE 'transaction_%' THEN
        v_target_kind := CASE WHEN p_request_type = 'transaction_add'
                              THEN NULL ELSE 'transaction' END;
    ELSIF p_request_type LIKE 'interest_%' THEN
        v_target_kind := CASE WHEN p_request_type = 'interest_add'
                              THEN NULL ELSE 'interest_entry' END;
    ELSE
        v_target_kind := CASE WHEN p_request_type = 'settlement_add'
                              THEN NULL ELSE 'settlement' END;
    END IF;

    IF p_request_type IN ('transaction_add', 'interest_add', 'settlement_add') THEN
        IF p_target_record_id IS NOT NULL THEN
            RAISE EXCEPTION 'Add requests must not specify a target record'
                USING ERRCODE = '22023';
        END IF;
    ELSE
        IF p_target_record_id IS NULL THEN
            RAISE EXCEPTION 'Edit and delete requests require a target record'
                USING ERRCODE = '22023';
        END IF;
    END IF;

    -- Delete requests carry no mutable data.
    IF p_request_type IN (
        'transaction_delete', 'interest_delete', 'settlement_delete'
    ) AND p_proposed_data <> '{}'::jsonb THEN
        RAISE EXCEPTION 'Delete requests must not contain proposed data'
            USING ERRCODE = '22023';
    END IF;

    -- Validate add/edit payload keys and values before storing the request.
    IF p_request_type IN ('transaction_add', 'transaction_edit', 'transaction_delete') THEN
        IF EXISTS (
            SELECT 1
              FROM jsonb_object_keys(p_proposed_data) AS k(key)
             WHERE key <> ALL (ARRAY[
                 'amount', 'type_from_creator', 'annual_interest_rate',
                 'transaction_date_ms', 'note'
             ])
        ) THEN
            RAISE EXCEPTION 'Transaction request contains unsupported fields'
                USING ERRCODE = '22023';
        END IF;

        IF p_request_type = 'transaction_add'
           AND NOT (p_proposed_data ?& ARRAY[
               'amount', 'type_from_creator', 'transaction_date_ms'
           ]) THEN
            RAISE EXCEPTION 'Transaction add requires amount, type and transaction date'
                USING ERRCODE = '22023';
        END IF;

        IF p_proposed_data ? 'amount' THEN
            IF jsonb_typeof(p_proposed_data->'amount') <> 'number' THEN
                RAISE EXCEPTION 'Transaction amount must be numeric'
                    USING ERRCODE = '22023';
            END IF;
            v_amount := (p_proposed_data->>'amount')::numeric;
            IF v_amount <= 0 OR v_amount > 9999999999999999.99
               OR v_amount <> round(v_amount, 2) THEN
                RAISE EXCEPTION 'Transaction amount must be positive and have at most two decimal places'
                    USING ERRCODE = '22023';
            END IF;
        END IF;

        IF p_proposed_data ? 'type_from_creator'
           AND (jsonb_typeof(p_proposed_data->'type_from_creator') <> 'string'
                OR p_proposed_data->>'type_from_creator' NOT IN ('GAVE', 'GOT')) THEN
            RAISE EXCEPTION 'Transaction type must be GAVE or GOT'
                USING ERRCODE = '22023';
        END IF;

        IF p_proposed_data ? 'annual_interest_rate' THEN
            IF jsonb_typeof(p_proposed_data->'annual_interest_rate') <> 'number' THEN
                RAISE EXCEPTION 'Annual interest rate must be numeric'
                    USING ERRCODE = '22023';
            END IF;
            v_rate := (p_proposed_data->>'annual_interest_rate')::numeric;
            IF v_rate < 0 OR v_rate > 1000 OR v_rate <> round(v_rate, 4) THEN
                RAISE EXCEPTION 'Annual interest rate must be between 0 and 1000 with at most four decimal places'
                    USING ERRCODE = '22023';
            END IF;
        END IF;

        IF p_proposed_data ? 'transaction_date_ms' THEN
            IF jsonb_typeof(p_proposed_data->'transaction_date_ms') <> 'number' THEN
                RAISE EXCEPTION 'Transaction date must be epoch milliseconds'
                    USING ERRCODE = '22023';
            END IF;
            IF (p_proposed_data->>'transaction_date_ms')::numeric
               <> trunc((p_proposed_data->>'transaction_date_ms')::numeric) THEN
                RAISE EXCEPTION 'Transaction date must be an integer epoch-millisecond value'
                    USING ERRCODE = '22023';
            END IF;
            v_date_ms := (p_proposed_data->>'transaction_date_ms')::bigint;
            IF v_date_ms <= 0 OR v_date_ms > 253402300799999 THEN
                RAISE EXCEPTION 'Transaction date is outside the supported range'
                    USING ERRCODE = '22023';
            END IF;
        END IF;

        IF p_proposed_data ? 'note' THEN
            IF jsonb_typeof(p_proposed_data->'note') <> 'string'
               OR length(p_proposed_data->>'note') > 2000 THEN
                RAISE EXCEPTION 'Transaction note must be text of at most 2000 characters'
                    USING ERRCODE = '22023';
            END IF;
        END IF;

        IF p_request_type = 'transaction_edit'
           AND p_proposed_data = '{}'::jsonb THEN
            RAISE EXCEPTION 'Edit request must contain at least one changed field'
                USING ERRCODE = '22023';
        END IF;

        IF p_request_type <> 'transaction_add' THEN
            PERFORM 1
              FROM public.online_party_transactions AS t
             WHERE t.id = p_target_record_id
               AND t.connection_id = p_connection_id
               AND t.record_status = 'active'
             FOR UPDATE;

            IF NOT FOUND THEN
                RAISE EXCEPTION 'Active transaction not found in this connection'
                    USING ERRCODE = 'P0002';
            END IF;

            IF p_request_type = 'transaction_delete' AND EXISTS (
                SELECT 1
                  FROM public.online_party_settlements AS s
                 WHERE s.transaction_id = p_target_record_id
                   AND s.connection_id = p_connection_id
                   AND s.record_status = 'active'
            ) THEN
                RAISE EXCEPTION 'Delete active settlements before deleting this transaction'
                    USING ERRCODE = '23514';
            END IF;
        END IF;

    ELSIF p_request_type IN ('interest_add', 'interest_edit', 'interest_delete') THEN
        IF EXISTS (
            SELECT 1
              FROM jsonb_object_keys(p_proposed_data) AS k(key)
             WHERE key <> ALL (ARRAY[
                 'amount', 'type_from_creator', 'transaction_date_ms', 'note'
             ])
        ) THEN
            RAISE EXCEPTION 'Interest request contains unsupported fields'
                USING ERRCODE = '22023';
        END IF;

        IF p_request_type = 'interest_add'
           AND NOT (p_proposed_data ?& ARRAY[
               'amount', 'type_from_creator', 'transaction_date_ms'
           ]) THEN
            RAISE EXCEPTION 'Interest add requires amount, type and transaction date'
                USING ERRCODE = '22023';
        END IF;

        IF p_proposed_data ? 'amount' THEN
            IF jsonb_typeof(p_proposed_data->'amount') <> 'number' THEN
                RAISE EXCEPTION 'Interest amount must be numeric'
                    USING ERRCODE = '22023';
            END IF;
            v_amount := (p_proposed_data->>'amount')::numeric;
            IF v_amount <= 0 OR v_amount > 9999999999999999.99
               OR v_amount <> round(v_amount, 2) THEN
                RAISE EXCEPTION 'Interest amount must be positive and have at most two decimal places'
                    USING ERRCODE = '22023';
            END IF;
        END IF;

        IF p_proposed_data ? 'type_from_creator'
           AND (jsonb_typeof(p_proposed_data->'type_from_creator') <> 'string'
                OR p_proposed_data->>'type_from_creator' NOT IN ('GAVE', 'GOT')) THEN
            RAISE EXCEPTION 'Interest type must be GAVE or GOT'
                USING ERRCODE = '22023';
        END IF;

        IF p_proposed_data ? 'transaction_date_ms' THEN
            IF jsonb_typeof(p_proposed_data->'transaction_date_ms') <> 'number' THEN
                RAISE EXCEPTION 'Interest date must be epoch milliseconds'
                    USING ERRCODE = '22023';
            END IF;
            IF (p_proposed_data->>'transaction_date_ms')::numeric
               <> trunc((p_proposed_data->>'transaction_date_ms')::numeric) THEN
                RAISE EXCEPTION 'Interest date must be an integer epoch-millisecond value'
                    USING ERRCODE = '22023';
            END IF;
            v_date_ms := (p_proposed_data->>'transaction_date_ms')::bigint;
            IF v_date_ms <= 0 OR v_date_ms > 253402300799999 THEN
                RAISE EXCEPTION 'Interest date is outside the supported range'
                    USING ERRCODE = '22023';
            END IF;
        END IF;

        IF p_proposed_data ? 'note' THEN
            IF jsonb_typeof(p_proposed_data->'note') <> 'string'
               OR length(p_proposed_data->>'note') > 2000 THEN
                RAISE EXCEPTION 'Interest note must be text of at most 2000 characters'
                    USING ERRCODE = '22023';
            END IF;
        END IF;

        IF p_request_type = 'interest_edit'
           AND p_proposed_data = '{}'::jsonb THEN
            RAISE EXCEPTION 'Edit request must contain at least one changed field'
                USING ERRCODE = '22023';
        END IF;

        IF p_request_type <> 'interest_add' THEN
            PERFORM 1
              FROM public.online_party_interest_entries AS i
             WHERE i.id = p_target_record_id
               AND i.connection_id = p_connection_id
               AND i.record_status = 'active'
             FOR UPDATE;

            IF NOT FOUND THEN
                RAISE EXCEPTION 'Active interest entry not found in this connection'
                    USING ERRCODE = 'P0002';
            END IF;
        END IF;

    ELSE
        IF EXISTS (
            SELECT 1
              FROM jsonb_object_keys(p_proposed_data) AS k(key)
             WHERE key <> ALL (ARRAY[
                 'transaction_id', 'amount', 'settlement_date_ms', 'note'
             ])
        ) THEN
            RAISE EXCEPTION 'Settlement request contains unsupported fields'
                USING ERRCODE = '22023';
        END IF;

        IF p_request_type = 'settlement_add'
           AND NOT (p_proposed_data ?& ARRAY[
               'transaction_id', 'amount', 'settlement_date_ms'
           ]) THEN
            RAISE EXCEPTION 'Settlement add requires transaction, amount and date'
                USING ERRCODE = '22023';
        END IF;

        IF p_proposed_data ? 'amount' THEN
            IF jsonb_typeof(p_proposed_data->'amount') <> 'number' THEN
                RAISE EXCEPTION 'Settlement amount must be numeric'
                    USING ERRCODE = '22023';
            END IF;
            v_amount := (p_proposed_data->>'amount')::numeric;
            IF v_amount <= 0 OR v_amount > 9999999999999999.99
               OR v_amount <> round(v_amount, 2) THEN
                RAISE EXCEPTION 'Settlement amount must be positive and have at most two decimal places'
                    USING ERRCODE = '22023';
            END IF;
        END IF;

        IF p_proposed_data ? 'settlement_date_ms' THEN
            IF jsonb_typeof(p_proposed_data->'settlement_date_ms') <> 'number' THEN
                RAISE EXCEPTION 'Settlement date must be epoch milliseconds'
                    USING ERRCODE = '22023';
            END IF;
            IF (p_proposed_data->>'settlement_date_ms')::numeric
               <> trunc((p_proposed_data->>'settlement_date_ms')::numeric) THEN
                RAISE EXCEPTION 'Settlement date must be an integer epoch-millisecond value'
                    USING ERRCODE = '22023';
            END IF;
            v_date_ms := (p_proposed_data->>'settlement_date_ms')::bigint;
            IF v_date_ms <= 0 OR v_date_ms > 253402300799999 THEN
                RAISE EXCEPTION 'Settlement date is outside the supported range'
                    USING ERRCODE = '22023';
            END IF;
        END IF;

        IF p_proposed_data ? 'transaction_id' THEN
            IF jsonb_typeof(p_proposed_data->'transaction_id') <> 'string' THEN
                RAISE EXCEPTION 'Settlement transaction ID must be a UUID string'
                    USING ERRCODE = '22023';
            END IF;
            v_transaction_id := (p_proposed_data->>'transaction_id')::uuid;
        END IF;

        IF p_proposed_data ? 'note' THEN
            IF jsonb_typeof(p_proposed_data->'note') <> 'string'
               OR length(p_proposed_data->>'note') > 2000 THEN
                RAISE EXCEPTION 'Settlement note must be text of at most 2000 characters'
                    USING ERRCODE = '22023';
            END IF;
        END IF;

        IF p_request_type = 'settlement_edit'
           AND p_proposed_data = '{}'::jsonb THEN
            RAISE EXCEPTION 'Edit request must contain at least one changed field'
                USING ERRCODE = '22023';
        END IF;

        IF p_request_type = 'settlement_add' THEN
            SELECT t.amount
              INTO v_target_amount
              FROM public.online_party_transactions AS t
             WHERE t.id = v_transaction_id
               AND t.connection_id = p_connection_id
               AND t.record_status = 'active'
             FOR UPDATE;

            IF NOT FOUND THEN
                RAISE EXCEPTION 'Active transaction not found in this connection'
                    USING ERRCODE = 'P0002';
            END IF;

            SELECT coalesce(sum(s.amount), 0)
              INTO v_existing_settlements
              FROM public.online_party_settlements AS s
             WHERE s.transaction_id = v_transaction_id
               AND s.connection_id = p_connection_id
               AND s.record_status = 'active';

            IF v_existing_settlements + v_amount > v_target_amount THEN
                RAISE EXCEPTION 'Settlement amount exceeds the outstanding principal'
                    USING ERRCODE = '23514';
            END IF;
        ELSIF p_request_type <> 'settlement_add' THEN
            PERFORM 1
              FROM public.online_party_settlements AS s
             WHERE s.id = p_target_record_id
               AND s.connection_id = p_connection_id
               AND s.record_status = 'active'
             FOR UPDATE;

            IF NOT FOUND THEN
                RAISE EXCEPTION 'Active settlement not found in this connection'
                    USING ERRCODE = 'P0002';
            END IF;
        END IF;
    END IF;

    INSERT INTO public.online_party_requests (
        connection_id,
        requester_id,
        request_type,
        target_kind,
        target_record_id,
        proposed_data,
        status,
        revision,
        idempotency_key
    )
    VALUES (
        p_connection_id,
        v_actor,
        p_request_type,
        v_target_kind,
        p_target_record_id,
        p_proposed_data,
        'pending',
        1,
        btrim(p_idempotency_key)
    )
    RETURNING id INTO v_request_id;

    INSERT INTO public.online_party_request_approvals (
        request_id,
        connection_id,
        revision,
        approver_id,
        approval_status
    )
    VALUES (
        v_request_id,
        p_connection_id,
        1,
        v_counterparty,
        'pending'
    );

    IF EXISTS (
        SELECT 1
        FROM public.online_party_auto_approval_settings s
        WHERE s.connection_id = p_connection_id
          AND s.user_id = v_actor
          AND s.enabled = true
    ) THEN
        PERFORM public.finalize_online_party_request_internal(
            v_request_id, v_actor, true, true, NULL
        );
    END IF;

    RETURN v_request_id;

EXCEPTION
    WHEN unique_violation THEN
        -- Return an identical idempotent retry if it committed concurrently.
        SELECT r.*
          INTO v_existing
          FROM public.online_party_requests AS r
         WHERE r.requester_id = v_actor
           AND r.idempotency_key = btrim(coalesce(p_idempotency_key, ''));

        IF FOUND
           AND v_existing.connection_id = p_connection_id
           AND v_existing.request_type = p_request_type
           AND v_existing.target_record_id IS NOT DISTINCT FROM p_target_record_id
           AND v_existing.proposed_data = p_proposed_data THEN
            RETURN v_existing.id;
        END IF;

        RAISE EXCEPTION 'A matching pending change already exists, or this idempotency key was already used'
            USING ERRCODE = '23505';
END;
$function$;
GRANT EXECUTE ON FUNCTION public.get_online_party_auto_approval(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.set_online_party_auto_approval(uuid,boolean) TO authenticated;
REVOKE ALL ON FUNCTION public.get_online_party_auto_approval(uuid) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.set_online_party_auto_approval(uuid,boolean) FROM PUBLIC, anon;

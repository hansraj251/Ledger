-- Online Party notification correction for Auto Approval.
-- Auto-approved requests notify the counterparty once with an Auto Approved message.
-- The requester does not receive a redundant Request Approved notification.
-- Manual approval notifications and rejection notifications remain unchanged.

CREATE OR REPLACE FUNCTION public.notify_online_party_approval_change()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_requester_id uuid;
    v_request_type text;
    v_auto_approved boolean := false;
    v_requester_name text;
    v_approver_name text;
    v_title text;
    v_body text;
    v_notification_type text;
BEGIN
    SELECT r.requester_id, r.request_type, r.auto_approved
      INTO v_requester_id, v_request_type, v_auto_approved
      FROM public.online_party_requests AS r
     WHERE r.id = NEW.request_id
       AND r.connection_id = NEW.connection_id;

    IF NOT FOUND THEN
        RETURN NEW;
    END IF;

    IF TG_OP = 'INSERT' AND NEW.approval_status = 'pending' THEN
        SELECT COALESCE(
            NULLIF(pg_catalog.btrim(u.raw_user_meta_data ->> 'full_name'), ''),
            NULLIF(pg_catalog.btrim(u.raw_user_meta_data ->> 'name'), ''),
            u.email,
            'A Ledger user'
        )
          INTO v_requester_name
          FROM auth.users AS u
         WHERE u.id = v_requester_id;

        IF v_auto_approved THEN
            v_title := 'Online Party Auto Approved';
            v_body := COALESCE(v_requester_name, 'Your contact') ||
                ' submitted a ' || pg_catalog.replace(v_request_type, '_', ' ') ||
                ' request. It was automatically approved and applied under Auto Approval.';
        ELSE
            v_title := 'Online Party approval required';
            v_body := COALESCE(v_requester_name, 'Your contact') ||
                ' submitted a ' || pg_catalog.replace(v_request_type, '_', ' ') ||
                ' request. Please review it.';
        END IF;

        PERFORM public.enqueue_online_party_notification(
            NEW.approver_id,
            'online_party_approval_required',
            v_title,
            v_body,
            NEW.connection_id,
            NEW.request_id,
            NEW.id,
            'online_party:approval-required:' || NEW.id::text
        );
        RETURN NEW;
    END IF;

    IF TG_OP = 'UPDATE'
       AND OLD.approval_status = 'pending'
       AND NEW.approval_status IN ('approved', 'rejected') THEN
        SELECT COALESCE(
            NULLIF(pg_catalog.btrim(u.raw_user_meta_data ->> 'full_name'), ''),
            NULLIF(pg_catalog.btrim(u.raw_user_meta_data ->> 'name'), ''),
            u.email,
            'Your contact'
        )
          INTO v_approver_name
          FROM auth.users AS u
         WHERE u.id = NEW.approver_id;

        IF NEW.approval_status = 'approved' AND v_auto_approved THEN
            RETURN NEW;
        ELSIF NEW.approval_status = 'approved' THEN
            v_notification_type := 'online_party_request_approved';
            v_title := 'Online Party request approved';
            v_body := COALESCE(v_approver_name, 'Your contact') ||
                ' approved your ' || pg_catalog.replace(v_request_type, '_', ' ') || ' request.';
        ELSE
            v_notification_type := 'online_party_request_rejected';
            v_title := 'Online Party request rejected';
            v_body := COALESCE(v_approver_name, 'Your contact') ||
                ' rejected your ' || pg_catalog.replace(v_request_type, '_', ' ') || ' request.';
        END IF;

        PERFORM public.enqueue_online_party_notification(
            v_requester_id,
            v_notification_type,
            v_title,
            v_body,
            NEW.connection_id,
            NEW.request_id,
            NEW.id,
            'online_party:approval-result:' || NEW.id::text || ':' || NEW.approval_status
        );
    END IF;

    RETURN NEW;
END;
$function$;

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
    v_auto_approval_eligible boolean := false;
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

    -- Evaluate the effective Auto Approval grant once while holding the connection lock.
    SELECT EXISTS (
        SELECT 1
          FROM public.online_party_auto_approval_settings AS s
          JOIN public.online_party_auto_approval_permissions AS p
            ON p.connection_id = s.connection_id
           AND p.requester_id = s.user_id
           AND p.approver_id = v_counterparty
           AND p.status = 'approved'
         WHERE s.connection_id = p_connection_id
           AND s.user_id = v_actor
           AND s.enabled = true
    ) INTO v_auto_approval_eligible;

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
    IF p_request_type IN ('transaction_add', 'transaction_edit') THEN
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

        IF p_request_type <> 'transaction_add'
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
        END IF;

    ELSIF p_request_type IN ('interest_add', 'interest_edit') THEN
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

        IF p_request_type <> 'interest_add'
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

        IF p_request_type <> 'settlement_add'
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
        idempotency_key,
        auto_approved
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
        btrim(p_idempotency_key),
        v_auto_approval_eligible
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

    IF v_auto_approval_eligible THEN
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

COMMENT ON FUNCTION public.notify_online_party_approval_change() IS
'Routes Online Party approval notifications. Auto-approved requests notify the counterparty as Auto Approved and suppress the redundant requester approval result.';

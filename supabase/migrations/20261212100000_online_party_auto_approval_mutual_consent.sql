-- Mutual-consent gate for Online Party Auto Approval.
-- The previously applied 20261211100000 migration is intentionally unchanged.

CREATE TABLE IF NOT EXISTS public.online_party_auto_approval_permissions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    connection_id uuid NOT NULL REFERENCES public.online_party_connections(id) ON DELETE CASCADE,
    requester_id uuid NOT NULL,
    approver_id uuid NOT NULL,
    status text NOT NULL CHECK (status IN ('pending','approved','rejected','revoked')),
    created_at timestamptz NOT NULL DEFAULT now(),
    decided_at timestamptz,
    revoked_at timestamptz,
    CONSTRAINT online_party_auto_approval_permissions_distinct_users
        CHECK (requester_id <> approver_id)
);

CREATE INDEX IF NOT EXISTS online_party_auto_approval_permissions_connection_idx
    ON public.online_party_auto_approval_permissions(connection_id, created_at DESC);
CREATE UNIQUE INDEX IF NOT EXISTS online_party_auto_approval_permissions_one_pending_idx
    ON public.online_party_auto_approval_permissions(connection_id, requester_id)
    WHERE status = 'pending';

ALTER TABLE public.online_party_auto_approval_permissions ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS online_party_auto_approval_permissions_member_select
    ON public.online_party_auto_approval_permissions;
CREATE POLICY online_party_auto_approval_permissions_member_select
ON public.online_party_auto_approval_permissions
FOR SELECT TO authenticated
USING (
    EXISTS (
        SELECT 1 FROM public.online_party_connections c
        WHERE c.id = connection_id AND c.status = 'accepted'
          AND (c.inviter_user_id = (SELECT auth.uid()) OR c.invitee_user_id = (SELECT auth.uid()))
    )
);

REVOKE ALL ON public.online_party_auto_approval_permissions FROM PUBLIC, anon, authenticated;
GRANT SELECT ON public.online_party_auto_approval_permissions TO authenticated;

CREATE OR REPLACE FUNCTION public.get_online_party_auto_approval(p_connection_id uuid)
RETURNS boolean
LANGUAGE plpgsql SECURITY DEFINER SET search_path TO ''
AS $$
DECLARE
    v_actor uuid := auth.uid();
    v_enabled boolean;
    v_counterparty uuid;
BEGIN
    IF v_actor IS NULL THEN
        RAISE EXCEPTION 'Authentication required' USING ERRCODE='28000';
    END IF;

    SELECT CASE WHEN c.inviter_user_id = v_actor THEN c.invitee_user_id ELSE c.inviter_user_id END
      INTO v_counterparty
      FROM public.online_party_connections c
     WHERE c.id = p_connection_id AND c.status = 'accepted'
       AND v_actor IN (c.inviter_user_id, c.invitee_user_id);

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Accepted Online Party connection not found' USING ERRCODE='42501';
    END IF;

    SELECT coalesce(s.enabled, false) AND EXISTS (
        SELECT 1
          FROM public.online_party_auto_approval_permissions p
         WHERE p.connection_id = p_connection_id
           AND p.requester_id = v_actor
           AND p.approver_id = v_counterparty
           AND p.status = 'approved'
    )
      INTO v_enabled
      FROM (SELECT 1) q
      LEFT JOIN public.online_party_auto_approval_settings s
        ON s.connection_id = p_connection_id AND s.user_id = v_actor;

    RETURN coalesce(v_enabled, false);
END;
$$;

CREATE OR REPLACE FUNCTION public.request_online_party_auto_approval(p_connection_id uuid)
RETURNS uuid
LANGUAGE plpgsql SECURITY DEFINER SET search_path TO ''
AS $$
DECLARE
    v_actor uuid := auth.uid();
    v_counterparty uuid;
    v_existing uuid;
    v_status text;
    v_id uuid;
BEGIN
    IF v_actor IS NULL THEN
        RAISE EXCEPTION 'Authentication required' USING ERRCODE='28000';
    END IF;

    SELECT CASE WHEN c.inviter_user_id = v_actor THEN c.invitee_user_id ELSE c.inviter_user_id END
      INTO v_counterparty
      FROM public.online_party_connections c
     WHERE c.id = p_connection_id AND c.status = 'accepted'
       AND v_actor IN (c.inviter_user_id, c.invitee_user_id)
     FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Accepted Online Party connection not found' USING ERRCODE='42501';
    END IF;

    SELECT p.id, p.status INTO v_existing, v_status
      FROM public.online_party_auto_approval_permissions p
     WHERE p.connection_id = p_connection_id
       AND p.requester_id = v_actor
       AND p.approver_id = v_counterparty
     ORDER BY p.created_at DESC
     LIMIT 1
     FOR UPDATE;

    IF v_status = 'approved' THEN
        INSERT INTO public.online_party_auto_approval_settings(connection_id,user_id,enabled,updated_at)
        VALUES(p_connection_id,v_actor,true,now())
        ON CONFLICT(connection_id,user_id)
        DO UPDATE SET enabled=true, updated_at=now();
        RETURN v_existing;
    ELSIF v_status = 'pending' THEN
        RETURN v_existing;
    END IF;

    INSERT INTO public.online_party_auto_approval_settings(connection_id,user_id,enabled,updated_at)
    VALUES(p_connection_id,v_actor,false,now())
    ON CONFLICT(connection_id,user_id)
    DO UPDATE SET enabled=false, updated_at=now();

    INSERT INTO public.online_party_auto_approval_permissions(
        connection_id, requester_id, approver_id, status
    ) VALUES (p_connection_id, v_actor, v_counterparty, 'pending')
    RETURNING id INTO v_id;

    RETURN v_id;

EXCEPTION
    WHEN unique_violation THEN
        SELECT p.id INTO v_id
          FROM public.online_party_auto_approval_permissions p
         WHERE p.connection_id = p_connection_id
           AND p.requester_id = v_actor
           AND p.approver_id = v_counterparty
           AND p.status = 'pending'
         ORDER BY p.created_at DESC
         LIMIT 1;
        IF v_id IS NOT NULL THEN
            RETURN v_id;
        END IF;
        RAISE;
END;
$$;

CREATE OR REPLACE FUNCTION public.respond_online_party_auto_approval_request(
    p_permission_request_id uuid,
    p_approve boolean
)
RETURNS text
LANGUAGE plpgsql SECURITY DEFINER SET search_path TO ''
AS $$
DECLARE
    v_actor uuid := auth.uid();
    v_connection_id uuid;
    v_permission public.online_party_auto_approval_permissions%ROWTYPE;
BEGIN
    IF v_actor IS NULL THEN
        RAISE EXCEPTION 'Authentication required' USING ERRCODE='28000';
    END IF;
    IF p_permission_request_id IS NULL OR p_approve IS NULL THEN
        RAISE EXCEPTION 'Invalid parameters' USING ERRCODE='22023';
    END IF;

    SELECT connection_id INTO v_connection_id
      FROM public.online_party_auto_approval_permissions
     WHERE id = p_permission_request_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Auto Approval permission request not found' USING ERRCODE='P0002';
    END IF;

    PERFORM 1 FROM public.online_party_connections c
     WHERE c.id = v_connection_id AND c.status = 'accepted'
       AND v_actor IN (c.inviter_user_id,c.invitee_user_id)
     FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Accepted Online Party connection not found' USING ERRCODE='42501';
    END IF;

    SELECT * INTO v_permission
      FROM public.online_party_auto_approval_permissions
     WHERE id = p_permission_request_id
     FOR UPDATE;

    IF v_permission.approver_id <> v_actor THEN
        RAISE EXCEPTION 'Only the requested party can respond' USING ERRCODE='42501';
    END IF;
    IF v_permission.status <> 'pending' THEN
        RAISE EXCEPTION 'This Auto Approval request is no longer pending' USING ERRCODE='P0001';
    END IF;

    UPDATE public.online_party_auto_approval_permissions
       SET status = CASE WHEN p_approve THEN 'approved' ELSE 'rejected' END,
           decided_at = now()
     WHERE id = p_permission_request_id;

    IF p_approve THEN
        INSERT INTO public.online_party_auto_approval_settings(connection_id,user_id,enabled,updated_at)
        VALUES(v_connection_id,v_permission.requester_id,true,now())
        ON CONFLICT(connection_id,user_id)
        DO UPDATE SET enabled=true, updated_at=now();
        RETURN 'approved';
    END IF;

    INSERT INTO public.online_party_auto_approval_settings(connection_id,user_id,enabled,updated_at)
    VALUES(v_connection_id,v_permission.requester_id,false,now())
    ON CONFLICT(connection_id,user_id)
    DO UPDATE SET enabled=false, updated_at=now();
    RETURN 'rejected';
END;
$$;

CREATE OR REPLACE FUNCTION public.revoke_online_party_auto_approval(
    p_connection_id uuid,
    p_requester_id uuid
)
RETURNS boolean
LANGUAGE plpgsql SECURITY DEFINER SET search_path TO ''
AS $$
DECLARE
    v_actor uuid := auth.uid();
    v_permission_id uuid;
BEGIN
    IF v_actor IS NULL THEN
        RAISE EXCEPTION 'Authentication required' USING ERRCODE='28000';
    END IF;
    IF p_connection_id IS NULL OR p_requester_id IS NULL OR p_requester_id = v_actor THEN
        RAISE EXCEPTION 'Invalid permission revocation' USING ERRCODE='22023';
    END IF;

    PERFORM 1 FROM public.online_party_connections c
     WHERE c.id = p_connection_id AND c.status = 'accepted'
       AND v_actor IN (c.inviter_user_id,c.invitee_user_id)
       AND p_requester_id IN (c.inviter_user_id,c.invitee_user_id)
     FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Accepted Online Party connection not found' USING ERRCODE='42501';
    END IF;

    UPDATE public.online_party_auto_approval_permissions
       SET status='revoked', revoked_at=now()
     WHERE connection_id=p_connection_id
       AND requester_id=p_requester_id
       AND approver_id=v_actor
       AND status='approved'
    RETURNING id INTO v_permission_id;

    IF v_permission_id IS NULL THEN
        RETURN false;
    END IF;

    INSERT INTO public.online_party_auto_approval_settings(connection_id,user_id,enabled,updated_at)
    VALUES(p_connection_id,p_requester_id,false,now())
    ON CONFLICT(connection_id,user_id)
    DO UPDATE SET enabled=false, updated_at=now();

    RETURN true;
END;
$$;

CREATE OR REPLACE FUNCTION public.set_online_party_auto_approval(p_connection_id uuid, p_enabled boolean)
RETURNS boolean
LANGUAGE plpgsql SECURITY DEFINER SET search_path TO ''
AS $$
DECLARE
    v_actor uuid := auth.uid();
    v_counterparty uuid;
BEGIN
    IF v_actor IS NULL THEN RAISE EXCEPTION 'Authentication required' USING ERRCODE='28000'; END IF;
    IF p_connection_id IS NULL OR p_enabled IS NULL THEN RAISE EXCEPTION 'Invalid parameters' USING ERRCODE='22023'; END IF;

    SELECT CASE WHEN c.inviter_user_id = v_actor THEN c.invitee_user_id ELSE c.inviter_user_id END
      INTO v_counterparty
      FROM public.online_party_connections c
     WHERE c.id=p_connection_id AND c.status='accepted'
       AND v_actor IN (c.inviter_user_id,c.invitee_user_id)
     FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Accepted Online Party connection not found' USING ERRCODE='42501'; END IF;

    IF p_enabled AND NOT EXISTS (
        SELECT 1 FROM public.online_party_auto_approval_permissions p
         WHERE p.connection_id=p_connection_id AND p.requester_id=v_actor
           AND p.approver_id=v_counterparty AND p.status='approved'
    ) THEN
        RAISE EXCEPTION 'The other party must approve Auto Approval first' USING ERRCODE='42501';
    END IF;

    INSERT INTO public.online_party_auto_approval_settings(connection_id,user_id,enabled,updated_at)
    VALUES(p_connection_id,v_actor,p_enabled,now())
    ON CONFLICT(connection_id,user_id)
    DO UPDATE SET enabled=EXCLUDED.enabled, updated_at=now();
    RETURN p_enabled;
END;
$$;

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
          JOIN public.online_party_auto_approval_permissions p
            ON p.connection_id = s.connection_id
           AND p.requester_id = s.user_id
           AND p.approver_id = v_counterparty
           AND p.status = 'approved'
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
GRANT EXECUTE ON FUNCTION public.request_online_party_auto_approval(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.respond_online_party_auto_approval_request(uuid,boolean) TO authenticated;
GRANT EXECUTE ON FUNCTION public.revoke_online_party_auto_approval(uuid,uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.set_online_party_auto_approval(uuid,boolean) TO authenticated;

REVOKE ALL ON FUNCTION public.get_online_party_auto_approval(uuid) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.request_online_party_auto_approval(uuid) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.respond_online_party_auto_approval_request(uuid,boolean) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.revoke_online_party_auto_approval(uuid,uuid) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.set_online_party_auto_approval(uuid,boolean) FROM PUBLIC, anon;

-- Align Ledger: Online Party foundation schema
-- Phase 1 only: tables, constraints, indexes, RLS, and read-only grants.
-- This migration does NOT alter Offline Party or Online Group tables/functions.
-- It intentionally does not add write RPCs yet. Those will be added in Phase 2
-- after this schema is reviewed and approved.
--
-- Interest accounting decisions:
--   * Same principal transaction and annual rate are shared by both parties.
--   * Interest timezone is fixed to Asia/Kolkata.
--   * Interest remains simple interest on a daily basis (365-day denominator).
--   * Only approved records are stored in the canonical ledger tables.

BEGIN;

CREATE TABLE IF NOT EXISTS public.online_party_connections (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),

    inviter_user_id uuid NOT NULL
        REFERENCES auth.users(id) ON DELETE CASCADE,

    -- NULL is permitted for invitations sent to an email that has not
    -- registered/linked a Ledger account yet. Acceptance binds this field.
    invitee_user_id uuid
        REFERENCES auth.users(id) ON DELETE CASCADE,

    invitee_email text NOT NULL,
    status text NOT NULL DEFAULT 'pending'
        CHECK (status IN ('pending', 'accepted', 'rejected', 'cancelled')),

    interest_timezone text NOT NULL DEFAULT 'Asia/Kolkata'
        CHECK (interest_timezone = 'Asia/Kolkata'),

    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    accepted_at timestamptz,

    CONSTRAINT online_party_connection_distinct_users
        CHECK (invitee_user_id IS NULL OR invitee_user_id <> inviter_user_id),

    CONSTRAINT online_party_connection_normalized_email
        CHECK (invitee_email = lower(btrim(invitee_email))),

    CONSTRAINT online_party_accepted_has_user
        CHECK (status <> 'accepted' OR invitee_user_id IS NOT NULL)
);

-- Prevent repeated pending invitations from the same sender to the same email.
CREATE UNIQUE INDEX IF NOT EXISTS uq_online_party_pending_inviter_email
    ON public.online_party_connections (inviter_user_id, invitee_email)
    WHERE status = 'pending';

-- Prevent duplicate active/pending relationships when both accounts are known,
-- regardless of which party initiated the invitation.
CREATE UNIQUE INDEX IF NOT EXISTS uq_online_party_active_pair
    ON public.online_party_connections (
        LEAST(inviter_user_id, invitee_user_id),
        GREATEST(inviter_user_id, invitee_user_id)
    )
    WHERE invitee_user_id IS NOT NULL
      AND status IN ('pending', 'accepted');

CREATE INDEX IF NOT EXISTS idx_online_party_connections_inviter_status
    ON public.online_party_connections (inviter_user_id, status, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_online_party_connections_invitee_status
    ON public.online_party_connections (invitee_user_id, status, created_at DESC)
    WHERE invitee_user_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_online_party_connections_invitee_email
    ON public.online_party_connections (invitee_email, status);


CREATE TABLE IF NOT EXISTS public.online_party_requests (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),

    connection_id uuid NOT NULL
        REFERENCES public.online_party_connections(id) ON DELETE RESTRICT,

    requester_id uuid NOT NULL
        REFERENCES auth.users(id) ON DELETE CASCADE,

    request_type text NOT NULL CHECK (
        request_type IN (
            'transaction_add',
            'transaction_edit',
            'transaction_delete',
            'interest_add',
            'interest_edit',
            'interest_delete',
            'settlement_add',
            'settlement_edit',
            'settlement_delete'
        )
    ),

    target_kind text CHECK (
        target_kind IS NULL OR target_kind IN ('transaction', 'interest_entry', 'settlement')
    ),

    target_record_id uuid,

    -- Validated by server-side RPCs before approval and finalization.
    proposed_data jsonb NOT NULL DEFAULT '{}'::jsonb
        CHECK (jsonb_typeof(proposed_data) = 'object'),

    status text NOT NULL DEFAULT 'pending'
        CHECK (status IN ('pending', 'approved', 'rejected', 'cancelled')),

    revision integer NOT NULL DEFAULT 1 CHECK (revision > 0),

    -- Polymorphic final record reference. The finalization RPC validates
    -- the target table and ID; a conventional FK is not possible here.
    resulting_record_id uuid,

    idempotency_key text NOT NULL,
    rejection_reason text,

    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    resolved_at timestamptz,

    CONSTRAINT online_party_request_requester_idempotency_unique
        UNIQUE (requester_id, idempotency_key),

    -- Composite keys let child rows prove they belong to the same connection
    -- and, for finalized ledger rows, to the original requesting user.
    CONSTRAINT online_party_request_id_connection_unique
        UNIQUE (id, connection_id),

    CONSTRAINT online_party_request_id_connection_requester_unique
        UNIQUE (id, connection_id, requester_id),

    CONSTRAINT online_party_request_target_shape CHECK (
        (
            request_type IN ('transaction_add', 'interest_add', 'settlement_add')
            AND target_kind IS NULL
            AND target_record_id IS NULL
        )
        OR
        (
            request_type IN ('transaction_edit', 'transaction_delete')
            AND target_kind = 'transaction'
            AND target_record_id IS NOT NULL
        )
        OR
        (
            request_type IN ('interest_edit', 'interest_delete')
            AND target_kind = 'interest_entry'
            AND target_record_id IS NOT NULL
        )
        OR
        (
            request_type IN ('settlement_edit', 'settlement_delete')
            AND target_kind = 'settlement'
            AND target_record_id IS NOT NULL
        )
    )
);

CREATE INDEX IF NOT EXISTS idx_online_party_requests_connection_status
    ON public.online_party_requests (connection_id, status, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_online_party_requests_requester_status
    ON public.online_party_requests (requester_id, status, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_online_party_requests_target
    ON public.online_party_requests (connection_id, target_kind, target_record_id)
    WHERE target_record_id IS NOT NULL;

-- A record can have only one active edit/delete request at a time.
CREATE UNIQUE INDEX IF NOT EXISTS uq_online_party_active_target_change
    ON public.online_party_requests (connection_id, target_kind, target_record_id)
    WHERE target_record_id IS NOT NULL
      AND request_type IN (
          'transaction_edit', 'transaction_delete',
          'interest_edit', 'interest_delete',
          'settlement_edit', 'settlement_delete'
      )
      AND status = 'pending';


CREATE TABLE IF NOT EXISTS public.online_party_request_approvals (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),

    request_id uuid NOT NULL,

    connection_id uuid NOT NULL
        REFERENCES public.online_party_connections(id) ON DELETE RESTRICT,

    revision integer NOT NULL CHECK (revision > 0),

    approver_id uuid NOT NULL
        REFERENCES auth.users(id) ON DELETE CASCADE,

    approval_status text NOT NULL DEFAULT 'pending'
        CHECK (approval_status IN ('pending', 'approved', 'rejected')),

    responded_at timestamptz,
    rejection_note text,
    created_at timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT online_party_approval_one_per_revision
        UNIQUE (request_id, revision, approver_id),

    CONSTRAINT online_party_approval_request_connection_fk
        FOREIGN KEY (request_id, connection_id)
        REFERENCES public.online_party_requests(id, connection_id)
        ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_online_party_approvals_connection_user
    ON public.online_party_request_approvals
        (connection_id, approver_id, approval_status);

CREATE INDEX IF NOT EXISTS idx_online_party_approvals_request_revision
    ON public.online_party_request_approvals
        (request_id, revision, approval_status);


CREATE TABLE IF NOT EXISTS public.online_party_transactions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),

    connection_id uuid NOT NULL
        REFERENCES public.online_party_connections(id) ON DELETE RESTRICT,

    created_by uuid NOT NULL
        REFERENCES auth.users(id) ON DELETE RESTRICT,

    amount numeric(18, 2) NOT NULL CHECK (amount > 0),

    -- GAVE means the creator sees "You Gave"; the other party sees "You Got".
    -- GOT means the creator sees "You Got"; the other party sees "You Gave".
    type_from_creator text NOT NULL CHECK (type_from_creator IN ('GAVE', 'GOT')),

    annual_interest_rate numeric(9, 4) NOT NULL DEFAULT 0
        CHECK (annual_interest_rate >= 0 AND annual_interest_rate <= 1000),

    transaction_date_ms bigint NOT NULL,
    note text NOT NULL DEFAULT '',

    record_status text NOT NULL DEFAULT 'active'
        CHECK (record_status IN ('active', 'deleted')),

    source_request_id uuid NOT NULL UNIQUE,

    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT online_party_transactions_source_request_owner_fk
        FOREIGN KEY (source_request_id, connection_id, created_by)
        REFERENCES public.online_party_requests(id, connection_id, requester_id)
        ON DELETE RESTRICT
);

CREATE INDEX IF NOT EXISTS idx_online_party_transactions_connection_date
    ON public.online_party_transactions
        (connection_id, transaction_date_ms DESC, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_online_party_transactions_connection_status
    ON public.online_party_transactions (connection_id, record_status);


CREATE TABLE IF NOT EXISTS public.online_party_settlements (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),

    connection_id uuid NOT NULL
        REFERENCES public.online_party_connections(id) ON DELETE RESTRICT,

    transaction_id uuid NOT NULL
        REFERENCES public.online_party_transactions(id) ON DELETE RESTRICT,

    created_by uuid NOT NULL
        REFERENCES auth.users(id) ON DELETE RESTRICT,

    amount numeric(18, 2) NOT NULL CHECK (amount > 0),
    settlement_date_ms bigint NOT NULL,
    note text NOT NULL DEFAULT '',

    record_status text NOT NULL DEFAULT 'active'
        CHECK (record_status IN ('active', 'deleted')),

    source_request_id uuid NOT NULL UNIQUE,

    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT online_party_settlements_source_request_owner_fk
        FOREIGN KEY (source_request_id, connection_id, created_by)
        REFERENCES public.online_party_requests(id, connection_id, requester_id)
        ON DELETE RESTRICT
);

CREATE INDEX IF NOT EXISTS idx_online_party_settlements_transaction_date
    ON public.online_party_settlements (transaction_id, settlement_date_ms, created_at);

CREATE INDEX IF NOT EXISTS idx_online_party_settlements_connection_status
    ON public.online_party_settlements (connection_id, record_status);


CREATE TABLE IF NOT EXISTS public.online_party_interest_entries (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),

    connection_id uuid NOT NULL
        REFERENCES public.online_party_connections(id) ON DELETE RESTRICT,

    created_by uuid NOT NULL
        REFERENCES auth.users(id) ON DELETE RESTRICT,

    amount numeric(18, 2) NOT NULL CHECK (amount > 0),

    -- GAVE means creator sees "Int. You Gave"; counterpart sees "Int. You Got".
    -- GOT means creator sees "Int. You Got"; counterpart sees "Int. You Gave".
    type_from_creator text NOT NULL CHECK (type_from_creator IN ('GAVE', 'GOT')),

    transaction_date_ms bigint NOT NULL,
    note text NOT NULL DEFAULT '',

    record_status text NOT NULL DEFAULT 'active'
        CHECK (record_status IN ('active', 'deleted')),

    source_request_id uuid NOT NULL UNIQUE,

    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT online_party_interest_entries_source_request_owner_fk
        FOREIGN KEY (source_request_id, connection_id, created_by)
        REFERENCES public.online_party_requests(id, connection_id, requester_id)
        ON DELETE RESTRICT
);

CREATE INDEX IF NOT EXISTS idx_online_party_interest_connection_date
    ON public.online_party_interest_entries
        (connection_id, transaction_date_ms DESC, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_online_party_interest_connection_status
    ON public.online_party_interest_entries (connection_id, record_status);


-- Security helper for read policies on connection-scoped tables.
-- It intentionally returns true only for the two bound users on an accepted connection.
CREATE OR REPLACE FUNCTION public.is_online_party_connection_member(p_connection_id uuid)
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path TO ''
AS $function$
    SELECT EXISTS (
        SELECT 1
        FROM public.online_party_connections c
        WHERE c.id = p_connection_id
          AND c.status = 'accepted'
          AND auth.uid() IS NOT NULL
          AND auth.uid() IN (c.inviter_user_id, c.invitee_user_id)
    );
$function$;

REVOKE ALL ON FUNCTION public.is_online_party_connection_member(uuid)
    FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.is_online_party_connection_member(uuid)
    TO authenticated;


-- RLS: connection participants can read their own invitation/connection.
ALTER TABLE public.online_party_connections ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.online_party_requests ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.online_party_request_approvals ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.online_party_transactions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.online_party_settlements ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.online_party_interest_entries ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS online_party_connections_select_participant
    ON public.online_party_connections;
CREATE POLICY online_party_connections_select_participant
    ON public.online_party_connections
    FOR SELECT TO authenticated
    USING (
        auth.uid() = inviter_user_id
        OR auth.uid() = invitee_user_id
        OR (
            status = 'pending'
            AND lower(coalesce(auth.jwt() ->> 'email', '')) = invitee_email
        )
    );

DROP POLICY IF EXISTS online_party_requests_select_member
    ON public.online_party_requests;
CREATE POLICY online_party_requests_select_member
    ON public.online_party_requests
    FOR SELECT TO authenticated
    USING (public.is_online_party_connection_member(connection_id));

DROP POLICY IF EXISTS online_party_approvals_select_member
    ON public.online_party_request_approvals;
CREATE POLICY online_party_approvals_select_member
    ON public.online_party_request_approvals
    FOR SELECT TO authenticated
    USING (public.is_online_party_connection_member(connection_id));

DROP POLICY IF EXISTS online_party_transactions_select_member
    ON public.online_party_transactions;
CREATE POLICY online_party_transactions_select_member
    ON public.online_party_transactions
    FOR SELECT TO authenticated
    USING (public.is_online_party_connection_member(connection_id));

DROP POLICY IF EXISTS online_party_settlements_select_member
    ON public.online_party_settlements;
CREATE POLICY online_party_settlements_select_member
    ON public.online_party_settlements
    FOR SELECT TO authenticated
    USING (public.is_online_party_connection_member(connection_id));

DROP POLICY IF EXISTS online_party_interest_select_member
    ON public.online_party_interest_entries;
CREATE POLICY online_party_interest_select_member
    ON public.online_party_interest_entries
    FOR SELECT TO authenticated
    USING (public.is_online_party_connection_member(connection_id));


-- No direct client writes. All mutations will be exposed through narrowly
-- scoped SECURITY DEFINER RPCs in the next migration.
REVOKE ALL ON TABLE
    public.online_party_connections,
    public.online_party_requests,
    public.online_party_request_approvals,
    public.online_party_transactions,
    public.online_party_settlements,
    public.online_party_interest_entries
FROM PUBLIC, anon, authenticated;

GRANT SELECT ON TABLE
    public.online_party_connections,
    public.online_party_requests,
    public.online_party_request_approvals,
    public.online_party_transactions,
    public.online_party_settlements,
    public.online_party_interest_entries
TO authenticated;

COMMIT;

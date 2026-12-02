-- Align Ledger: permanent deletion of a fully settled Online Party.
-- Requires Online Party Phase 1, Phase 2A, Phase 2B and (optionally)
-- the Online Party notification outbox migration.
--
-- The connection row is locked before validation. Existing Online Party
-- accounting RPCs also lock this row, so a new request/approval cannot race
-- the balance check and cleanup. All deletes run in one transaction.

BEGIN;

CREATE OR REPLACE FUNCTION public.delete_online_party_connection(
    p_connection_id uuid
)
RETURNS uuid
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
    v_actor uuid := auth.uid();
    v_connection public.online_party_connections%ROWTYPE;
    v_net_principal numeric := 0;
    v_remaining_receivable_interest numeric := 0;
    v_remaining_payable_interest numeric := 0;
BEGIN
    IF v_actor IS NULL THEN
        RAISE EXCEPTION 'Authentication required'
            USING ERRCODE = '28000';
    END IF;

    IF p_connection_id IS NULL THEN
        RAISE EXCEPTION 'Online Party connection ID is required'
            USING ERRCODE = '22023';
    END IF;

    -- Lock the shared connection. Submit/approve RPCs use the same lock.
    SELECT c.*
      INTO v_connection
      FROM public.online_party_connections AS c
     WHERE c.id = p_connection_id
       AND c.status = 'accepted'
       AND v_actor IN (c.inviter_user_id, c.invitee_user_id)
     FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Accepted Online Party connection not found or access denied'
            USING ERRCODE = '42501';
    END IF;

    -- Do not destroy a connection while either participant has an unresolved
    -- transaction, settlement or interest request awaiting approval.
    IF EXISTS (
        SELECT 1
          FROM public.online_party_requests AS r
         WHERE r.connection_id = p_connection_id
           AND r.status = 'pending'
    ) THEN
        RAISE EXCEPTION 'Resolve all pending Online Party requests before deletion'
            USING ERRCODE = '55000';
    END IF;

    -- Match the Online Party screen's net principal position, including all
    -- active transactions and their active settlements.
    SELECT COALESCE(
        SUM(
            CASE
                WHEN (
                    (t.created_by = v_actor AND t.type_from_creator = 'GAVE')
                    OR
                    (t.created_by <> v_actor AND t.type_from_creator = 'GOT')
                )
                THEN GREATEST(t.amount - COALESCE(s.settled_amount, 0), 0)
                ELSE -GREATEST(t.amount - COALESCE(s.settled_amount, 0), 0)
            END
        ),
        0
    )
      INTO v_net_principal
      FROM public.online_party_transactions AS t
      LEFT JOIN LATERAL (
          SELECT COALESCE(SUM(st.amount), 0) AS settled_amount
            FROM public.online_party_settlements AS st
           WHERE st.transaction_id = t.id
             AND st.connection_id = p_connection_id
             AND st.record_status = 'active'
      ) AS s ON TRUE
     WHERE t.connection_id = p_connection_id
       AND t.record_status = 'active';

    IF ABS(v_net_principal) > 0.01 THEN
        RAISE EXCEPTION
            'Online Party cannot be deleted: principal balance is not settled. Net outstanding balance: %',
            ROUND(v_net_principal, 2)
            USING ERRCODE = '23514';
    END IF;

    -- Use the canonical interest engine, which includes accrued simple
    -- interest plus approved interest-account entries, as of server time.
    SELECT ip.remaining_receivable, ip.remaining_payable
      INTO v_remaining_receivable_interest, v_remaining_payable_interest
      FROM public.get_online_party_interest_position(
          p_connection_id,
          (EXTRACT(EPOCH FROM clock_timestamp()) * 1000)::bigint
      ) AS ip;

    v_remaining_receivable_interest := COALESCE(v_remaining_receivable_interest, 0);
    v_remaining_payable_interest := COALESCE(v_remaining_payable_interest, 0);

    IF v_remaining_receivable_interest > 0.01
       OR v_remaining_payable_interest > 0.01 THEN
        RAISE EXCEPTION
            'Online Party cannot be deleted: interest is not fully settled. Remaining receivable: %, remaining payable: %',
            ROUND(v_remaining_receivable_interest, 2),
            ROUND(v_remaining_payable_interest, 2)
            USING ERRCODE = '23514';
    END IF;

    -- Remove queued/sent outbox records that still reference this connection.
    -- Dynamic SQL keeps this migration compatible if notifications are not installed.
    IF pg_catalog.to_regclass('public.online_party_notification_outbox') IS NOT NULL THEN
        EXECUTE
            'DELETE FROM public.online_party_notification_outbox
              WHERE data ->> ''connection_id'' = $1'
        USING p_connection_id::text;
    END IF;

    -- Explicit child-first cleanup is required because the canonical schema
    -- intentionally uses ON DELETE RESTRICT for accounting/audit integrity.
    DELETE FROM public.online_party_request_approvals
     WHERE connection_id = p_connection_id;

    DELETE FROM public.online_party_settlements
     WHERE connection_id = p_connection_id;

    DELETE FROM public.online_party_transactions
     WHERE connection_id = p_connection_id;

    DELETE FROM public.online_party_interest_entries
     WHERE connection_id = p_connection_id;

    DELETE FROM public.online_party_requests
     WHERE connection_id = p_connection_id;

    DELETE FROM public.online_party_connections
     WHERE id = p_connection_id;

    RETURN p_connection_id;
END;
$function$;

REVOKE ALL ON FUNCTION public.delete_online_party_connection(uuid)
    FROM PUBLIC, anon;

GRANT EXECUTE ON FUNCTION public.delete_online_party_connection(uuid)
    TO authenticated;

COMMIT;

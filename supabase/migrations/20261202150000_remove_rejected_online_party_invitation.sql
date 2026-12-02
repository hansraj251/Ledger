-- Remove a rejected Online Party invitation from both participants' Home lists.
-- This RPC is intentionally separate from delete_online_party_connection,
-- which is reserved for accepted, fully settled connections.
CREATE OR REPLACE FUNCTION public.remove_rejected_online_party_invitation(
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
BEGIN
    IF v_actor IS NULL THEN
        RAISE EXCEPTION 'Authentication required'
            USING ERRCODE = '28000';
    END IF;

    IF p_connection_id IS NULL THEN
        RAISE EXCEPTION 'Connection ID is required'
            USING ERRCODE = '22023';
    END IF;

    SELECT c.*
      INTO v_connection
      FROM public.online_party_connections AS c
     WHERE c.id = p_connection_id
     FOR UPDATE;

    -- Idempotent retry: if the other participant already removed it,
    -- the local client can safely clear its stale cache too.
    IF NOT FOUND THEN
        RETURN p_connection_id;
    END IF;

    IF v_actor <> v_connection.inviter_user_id
       AND v_actor IS DISTINCT FROM v_connection.invitee_user_id THEN
        RAISE EXCEPTION 'Only a participant can remove this rejected invitation'
            USING ERRCODE = '42501';
    END IF;

    IF v_connection.status <> 'rejected' THEN
        RAISE EXCEPTION 'Only a rejected invitation can be removed here'
            USING ERRCODE = '55000';
    END IF;

    -- Clear queued notifications if the optional outbox table exists.
    IF pg_catalog.to_regclass('public.online_party_notification_outbox') IS NOT NULL THEN
        EXECUTE
            'DELETE FROM public.online_party_notification_outbox
              WHERE data ->> ''connection_id'' = $1'
        USING p_connection_id::text;
    END IF;

    DELETE FROM public.online_party_connections
     WHERE id = p_connection_id
       AND status = 'rejected';

    RETURN p_connection_id;
END;
$function$;

REVOKE ALL ON FUNCTION public.remove_rejected_online_party_invitation(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.remove_rejected_online_party_invitation(uuid) TO authenticated;

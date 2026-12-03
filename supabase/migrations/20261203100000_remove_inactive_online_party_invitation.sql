-- Remove rejected or cancelled Online Party invitations
-- for either participant.
-- Accepted connections must use the separate settled-connection deletion flow.

CREATE OR REPLACE FUNCTION public.remove_inactive_online_party_invitation(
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

    -- Idempotent retry if already removed by the other participant.
    IF NOT FOUND THEN
        RETURN p_connection_id;
    END IF;

    IF v_actor <> v_connection.inviter_user_id
       AND v_actor IS DISTINCT FROM v_connection.invitee_user_id THEN
        RAISE EXCEPTION 'Only a participant can remove this invitation'
            USING ERRCODE = '42501';
    END IF;

    IF v_connection.status NOT IN ('rejected', 'cancelled') THEN
        RAISE EXCEPTION 'Only rejected or cancelled invitations can be removed here'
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
       AND status IN ('rejected', 'cancelled');

    RETURN p_connection_id;
END;
$function$;

REVOKE ALL ON FUNCTION public.remove_inactive_online_party_invitation(uuid)
    FROM PUBLIC, anon;

GRANT EXECUTE ON FUNCTION public.remove_inactive_online_party_invitation(uuid)
    TO authenticated;

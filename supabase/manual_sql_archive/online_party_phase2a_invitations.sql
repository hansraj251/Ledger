-- Align Ledger: Online Party Phase 2A
-- Invitation lifecycle RPCs only.
-- Requires Phase 1: online_party_connections and its SELECT RLS policy.
-- Does NOT modify Offline Party or Online Group objects.
--
-- This migration adds:
--   1. send_online_party_invitation(email)
--   2. respond_online_party_invitation(connection_id, accept)
--   3. cancel_online_party_invitation(connection_id)
--
-- Ledger request/approval/finalization RPCs, notification-outbox integration,
-- and the settlement-to-transaction composite FK are intentionally reserved
-- for Phase 2B after the invitation lifecycle is tested.

BEGIN;

CREATE OR REPLACE FUNCTION public.send_online_party_invitation(
    p_invitee_email text
)
RETURNS uuid
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
    v_actor uuid := auth.uid();
    v_email text;
    v_invitee_id uuid;
    v_connection_id uuid;
BEGIN
    IF v_actor IS NULL THEN
        RAISE EXCEPTION 'Authentication required'
            USING ERRCODE = '28000';
    END IF;

    v_email := lower(btrim(coalesce(p_invitee_email, '')));

    IF v_email = '' OR length(v_email) > 320
       OR position('@' IN v_email) < 2
       OR position(' ' IN v_email) > 0 THEN
        RAISE EXCEPTION 'A valid recipient email address is required'
            USING ERRCODE = '22023';
    END IF;

    SELECT u.id
      INTO v_invitee_id
      FROM auth.users AS u
     WHERE lower(u.email) = v_email
       AND coalesce(u.email_confirmed_at, u.confirmed_at) IS NOT NULL
     LIMIT 1;

    IF v_invitee_id = v_actor THEN
        RAISE EXCEPTION 'You cannot invite your own account'
            USING ERRCODE = '22023';
    END IF;

    -- If this sender already has the same pending invitation, return it.
    SELECT c.id
      INTO v_connection_id
      FROM public.online_party_connections AS c
     WHERE c.inviter_user_id = v_actor
       AND c.invitee_email = v_email
       AND c.status = 'pending'
     ORDER BY c.created_at DESC
     LIMIT 1;

    IF v_connection_id IS NOT NULL THEN
        RETURN v_connection_id;
    END IF;

    -- An already accepted or pending connection in either direction must not
    -- be duplicated. The unique pair index remains the final concurrency guard.
    IF v_invitee_id IS NOT NULL AND EXISTS (
        SELECT 1
          FROM public.online_party_connections AS c
         WHERE c.invitee_user_id IS NOT NULL
           AND c.status IN ('pending', 'accepted')
           AND LEAST(c.inviter_user_id, c.invitee_user_id)
               = LEAST(v_actor, v_invitee_id)
           AND GREATEST(c.inviter_user_id, c.invitee_user_id)
               = GREATEST(v_actor, v_invitee_id)
    ) THEN
        RAISE EXCEPTION 'An active or pending Online Party connection already exists'
            USING ERRCODE = '23505';
    END IF;

    INSERT INTO public.online_party_connections (
        inviter_user_id,
        invitee_user_id,
        invitee_email,
        status,
        interest_timezone
    )
    VALUES (
        v_actor,
        v_invitee_id,
        v_email,
        'pending',
        'Asia/Kolkata'
    )
    RETURNING id INTO v_connection_id;

    RETURN v_connection_id;

EXCEPTION
    WHEN unique_violation THEN
        -- Handle a concurrent duplicate of this exact invitation gracefully.
        SELECT c.id
          INTO v_connection_id
          FROM public.online_party_connections AS c
         WHERE c.inviter_user_id = v_actor
           AND c.invitee_email = v_email
           AND c.status = 'pending'
         ORDER BY c.created_at DESC
         LIMIT 1;

        IF v_connection_id IS NOT NULL THEN
            RETURN v_connection_id;
        END IF;

        RAISE EXCEPTION 'An active or pending Online Party connection already exists'
            USING ERRCODE = '23505';
END;
$function$;


CREATE OR REPLACE FUNCTION public.respond_online_party_invitation(
    p_connection_id uuid,
    p_accept boolean
)
RETURNS uuid
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
    v_actor uuid := auth.uid();
    v_connection public.online_party_connections%ROWTYPE;
    v_email text;
BEGIN
    IF v_actor IS NULL THEN
        RAISE EXCEPTION 'Authentication required'
            USING ERRCODE = '28000';
    END IF;

    IF p_connection_id IS NULL OR p_accept IS NULL THEN
        RAISE EXCEPTION 'Connection ID and response are required'
            USING ERRCODE = '22023';
    END IF;

    SELECT c.*
      INTO v_connection
      FROM public.online_party_connections AS c
     WHERE c.id = p_connection_id
     FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Invitation not found'
            USING ERRCODE = 'P0002';
    END IF;

    IF v_connection.status <> 'pending' THEN
        RAISE EXCEPTION 'This invitation is no longer pending'
            USING ERRCODE = '55000';
    END IF;

    IF v_connection.inviter_user_id = v_actor THEN
        RAISE EXCEPTION 'The inviter cannot accept or reject their own invitation'
            USING ERRCODE = '42501';
    END IF;

    -- Invitations to an unregistered email are bound to the first signed-in
    -- account whose verified JWT email matches the invited address.
    IF v_connection.invitee_user_id IS NULL THEN
        -- Read the account email from auth.users and require it to be confirmed;
        -- do not rely solely on a client-supplied email value.
        SELECT lower(u.email)
          INTO v_email
          FROM auth.users AS u
         WHERE u.id = v_actor
           AND coalesce(u.email_confirmed_at, u.confirmed_at) IS NOT NULL;

        IF v_email IS NULL OR v_email <> v_connection.invitee_email THEN
            RAISE EXCEPTION 'A confirmed account with the invited email is required'
                USING ERRCODE = '42501';
        END IF;
    ELSIF v_connection.invitee_user_id <> v_actor THEN
        RAISE EXCEPTION 'Only the invited account can respond to this invitation'
            USING ERRCODE = '42501';
    END IF;

    IF p_accept THEN
        -- Prevent acceptance if another active/pending connection exists in
        -- the opposite direction. The unique pair index is the final guard.
        IF EXISTS (
            SELECT 1
              FROM public.online_party_connections AS c
             WHERE c.id <> v_connection.id
               AND c.invitee_user_id IS NOT NULL
               AND c.status IN ('pending', 'accepted')
               AND LEAST(c.inviter_user_id, c.invitee_user_id)
                   = LEAST(v_connection.inviter_user_id, v_actor)
               AND GREATEST(c.inviter_user_id, c.invitee_user_id)
                   = GREATEST(v_connection.inviter_user_id, v_actor)
        ) THEN
            RAISE EXCEPTION 'Another active or pending connection already exists between these accounts'
                USING ERRCODE = '23505';
        END IF;

        UPDATE public.online_party_connections
           SET invitee_user_id = v_actor,
               status = 'accepted',
               accepted_at = now(),
               updated_at = now()
         WHERE id = v_connection.id;
    ELSE
        UPDATE public.online_party_connections
           SET invitee_user_id = v_actor,
               status = 'rejected',
               updated_at = now()
         WHERE id = v_connection.id;
    END IF;

    RETURN v_connection.id;

EXCEPTION
    WHEN unique_violation THEN
        RAISE EXCEPTION 'Another active or pending connection already exists between these accounts'
            USING ERRCODE = '23505';
END;
$function$;


CREATE OR REPLACE FUNCTION public.cancel_online_party_invitation(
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

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Invitation not found'
            USING ERRCODE = 'P0002';
    END IF;

    IF v_connection.inviter_user_id <> v_actor THEN
        RAISE EXCEPTION 'Only the inviter can cancel this invitation'
            USING ERRCODE = '42501';
    END IF;

    IF v_connection.status <> 'pending' THEN
        RAISE EXCEPTION 'Only a pending invitation can be cancelled'
            USING ERRCODE = '55000';
    END IF;

    UPDATE public.online_party_connections
       SET status = 'cancelled',
           updated_at = now()
     WHERE id = v_connection.id;

    RETURN v_connection.id;
END;
$function$;


-- RPCs are callable by signed-in users only. SECURITY DEFINER ownership is
-- expected to be postgres, with an empty search_path and fully qualified names.
REVOKE ALL ON FUNCTION public.send_online_party_invitation(text)
    FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.respond_online_party_invitation(uuid, boolean)
    FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.cancel_online_party_invitation(uuid)
    FROM PUBLIC, anon;

GRANT EXECUTE ON FUNCTION public.send_online_party_invitation(text)
    TO authenticated;
GRANT EXECUTE ON FUNCTION public.respond_online_party_invitation(uuid, boolean)
    TO authenticated;
GRANT EXECUTE ON FUNCTION public.cancel_online_party_invitation(uuid)
    TO authenticated;

COMMIT;

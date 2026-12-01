-- Align Ledger: Online Party push notifications.
-- Uses the existing user_fcm_tokens table and send-group-notifications worker.
-- Does not alter Offline Party or Online Group tables/functions.

BEGIN;

CREATE TABLE IF NOT EXISTS public.online_party_notification_outbox (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    recipient_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    title text NOT NULL,
    body text NOT NULL,
    data jsonb NOT NULL DEFAULT '{}'::jsonb
        CHECK (jsonb_typeof(data) = 'object'),
    dedupe_key text,
    status text NOT NULL DEFAULT 'pending'
        CHECK (status IN ('pending', 'processing', 'sent', 'failed')),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    last_error text,
    created_at timestamptz NOT NULL DEFAULT now(),
    locked_at timestamptz,
    processed_at timestamptz
);

CREATE INDEX IF NOT EXISTS online_party_notification_outbox_pending_idx
    ON public.online_party_notification_outbox(created_at)
    WHERE status IN ('pending', 'processing');

CREATE UNIQUE INDEX IF NOT EXISTS online_party_notification_outbox_dedupe_uidx
    ON public.online_party_notification_outbox(dedupe_key)
    WHERE dedupe_key IS NOT NULL;

ALTER TABLE public.online_party_notification_outbox ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON TABLE public.online_party_notification_outbox
    FROM PUBLIC, anon, authenticated;
GRANT ALL ON TABLE public.online_party_notification_outbox TO service_role;

CREATE OR REPLACE FUNCTION public.enqueue_online_party_notification(
    p_recipient_user_id uuid,
    p_type text,
    p_title text,
    p_body text,
    p_connection_id uuid DEFAULT NULL,
    p_request_id uuid DEFAULT NULL,
    p_approval_id uuid DEFAULT NULL,
    p_dedupe_key text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
    IF p_recipient_user_id IS NULL THEN
        RETURN;
    END IF;

    INSERT INTO public.online_party_notification_outbox (
        recipient_user_id,
        title,
        body,
        data,
        dedupe_key
    )
    VALUES (
        p_recipient_user_id,
        p_title,
        p_body,
        pg_catalog.jsonb_strip_nulls(pg_catalog.jsonb_build_object(
            'type', p_type,
            'connection_id', p_connection_id,
            'online_party_request_id', p_request_id,
            'online_party_approval_id', p_approval_id
        )),
        p_dedupe_key
    )
    ON CONFLICT (dedupe_key)
        WHERE dedupe_key IS NOT NULL
        DO NOTHING;
END;
$function$;

REVOKE ALL ON FUNCTION public.enqueue_online_party_notification(
    uuid, text, text, text, uuid, uuid, uuid, text
) FROM PUBLIC, anon, authenticated;

CREATE OR REPLACE FUNCTION public.notify_online_party_connection_change()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_recipient uuid;
    v_actor_name text;
    v_type text;
    v_title text;
    v_body text;
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'pending' THEN
            RETURN NEW;
        END IF;

        v_recipient := NEW.invitee_user_id;
        IF v_recipient IS NULL THEN
            SELECT u.id
              INTO v_recipient
              FROM auth.users AS u
             WHERE pg_catalog.lower(pg_catalog.btrim(u.email)) = NEW.invitee_email
               AND COALESCE(u.email_confirmed_at, u.confirmed_at) IS NOT NULL
             ORDER BY u.created_at
             LIMIT 1;
        END IF;

        SELECT COALESCE(
            NULLIF(pg_catalog.btrim(u.raw_user_meta_data ->> 'full_name'), ''),
            NULLIF(pg_catalog.btrim(u.raw_user_meta_data ->> 'name'), ''),
            u.email,
            'A Ledger user'
        )
          INTO v_actor_name
          FROM auth.users AS u
         WHERE u.id = NEW.inviter_user_id;

        v_type := 'online_party_invitation_received';
        v_title := 'Online Party invitation';
        v_body := COALESCE(v_actor_name, 'A Ledger user') ||
            ' invited you to connect as an Online Party.';

        PERFORM public.enqueue_online_party_notification(
            v_recipient, v_type, v_title, v_body,
            NEW.id, NULL, NULL,
            CASE WHEN v_recipient IS NULL THEN NULL
                 ELSE 'online_party:invite:' || NEW.id::text || ':' || v_recipient::text END
        );
        RETURN NEW;
    END IF;

    IF OLD.status IS DISTINCT FROM NEW.status THEN
        IF OLD.status = 'pending' AND NEW.status = 'accepted' THEN
            v_recipient := NEW.inviter_user_id;
            SELECT COALESCE(
                NULLIF(pg_catalog.btrim(u.raw_user_meta_data ->> 'full_name'), ''),
                NULLIF(pg_catalog.btrim(u.raw_user_meta_data ->> 'name'), ''),
                u.email,
                'Your contact'
            )
              INTO v_actor_name
              FROM auth.users AS u
             WHERE u.id = NEW.invitee_user_id;
            v_type := 'online_party_invitation_accepted';
            v_title := 'Online Party connected';
            v_body := COALESCE(v_actor_name, 'Your contact') ||
                ' accepted your Online Party invitation.';

        ELSIF OLD.status = 'pending' AND NEW.status = 'rejected' THEN
            v_recipient := NEW.inviter_user_id;
            SELECT COALESCE(
                NULLIF(pg_catalog.btrim(u.raw_user_meta_data ->> 'full_name'), ''),
                NULLIF(pg_catalog.btrim(u.raw_user_meta_data ->> 'name'), ''),
                u.email,
                'Your contact'
            )
              INTO v_actor_name
              FROM auth.users AS u
             WHERE u.id = NEW.invitee_user_id;
            v_type := 'online_party_invitation_rejected';
            v_title := 'Online Party invitation declined';
            v_body := COALESCE(v_actor_name, 'Your contact') ||
                ' declined your Online Party invitation.';

        ELSIF OLD.status = 'pending' AND NEW.status = 'cancelled' THEN
            v_recipient := NEW.invitee_user_id;
            SELECT COALESCE(
                NULLIF(pg_catalog.btrim(u.raw_user_meta_data ->> 'full_name'), ''),
                NULLIF(pg_catalog.btrim(u.raw_user_meta_data ->> 'name'), ''),
                u.email,
                'The inviter'
            )
              INTO v_actor_name
              FROM auth.users AS u
             WHERE u.id = NEW.inviter_user_id;
            v_type := 'online_party_invitation_cancelled';
            v_title := 'Online Party invitation cancelled';
            v_body := COALESCE(v_actor_name, 'The inviter') ||
                ' cancelled the Online Party invitation.';
        ELSE
            RETURN NEW;
        END IF;

        PERFORM public.enqueue_online_party_notification(
            v_recipient, v_type, v_title, v_body,
            NEW.id, NULL, NULL,
            'online_party:connection:' || NEW.id::text || ':' || NEW.status
        );
    END IF;

    RETURN NEW;
END;
$function$;

REVOKE ALL ON FUNCTION public.notify_online_party_connection_change()
    FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_notify_online_party_connection_change
    ON public.online_party_connections;
CREATE TRIGGER trg_notify_online_party_connection_change
AFTER INSERT OR UPDATE OF status ON public.online_party_connections
FOR EACH ROW
EXECUTE FUNCTION public.notify_online_party_connection_change();

-- If an invitation was sent to an address before its Ledger account existed,
-- notify that account when the email becomes confirmed. Acceptance still
-- happens explicitly through respond_online_party_invitation().
CREATE OR REPLACE FUNCTION public.notify_online_party_account_confirmed()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_connection record;
    v_sender_name text;
BEGIN
    IF COALESCE(NEW.email_confirmed_at, NEW.confirmed_at) IS NULL
       OR NEW.email IS NULL THEN
        RETURN NEW;
    END IF;

    IF TG_OP = 'UPDATE' THEN
        IF OLD.email IS NOT DISTINCT FROM NEW.email
           AND OLD.email_confirmed_at IS NOT DISTINCT FROM NEW.email_confirmed_at
           AND OLD.confirmed_at IS NOT DISTINCT FROM NEW.confirmed_at THEN
            RETURN NEW;
        END IF;
    END IF;

    FOR v_connection IN
        SELECT c.id, c.inviter_user_id
          FROM public.online_party_connections AS c
         WHERE c.status = 'pending'
           AND c.invitee_user_id IS NULL
           AND c.invitee_email = pg_catalog.lower(pg_catalog.btrim(NEW.email))
    LOOP
        SELECT COALESCE(
            NULLIF(pg_catalog.btrim(u.raw_user_meta_data ->> 'full_name'), ''),
            NULLIF(pg_catalog.btrim(u.raw_user_meta_data ->> 'name'), ''),
            u.email,
            'A Ledger user'
        )
          INTO v_sender_name
          FROM auth.users AS u
         WHERE u.id = v_connection.inviter_user_id;

        PERFORM public.enqueue_online_party_notification(
            NEW.id,
            'online_party_invitation_received',
            'Online Party invitation',
            COALESCE(v_sender_name, 'A Ledger user') ||
                ' invited you to connect as an Online Party.',
            v_connection.id,
            NULL,
            NULL,
            'online_party:invite:' || v_connection.id::text || ':' || NEW.id::text
        );
    END LOOP;

    RETURN NEW;
END;
$function$;

REVOKE ALL ON FUNCTION public.notify_online_party_account_confirmed()
    FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_notify_online_party_account_confirmed ON auth.users;
CREATE TRIGGER trg_notify_online_party_account_confirmed
AFTER INSERT OR UPDATE OF email, email_confirmed_at, confirmed_at
ON auth.users
FOR EACH ROW
EXECUTE FUNCTION public.notify_online_party_account_confirmed();

CREATE OR REPLACE FUNCTION public.notify_online_party_approval_change()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_requester_id uuid;
    v_request_type text;
    v_requester_name text;
    v_approver_name text;
    v_title text;
    v_body text;
    v_notification_type text;
BEGIN
    SELECT r.requester_id, r.request_type
      INTO v_requester_id, v_request_type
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

        v_title := 'Online Party approval required';
        v_body := COALESCE(v_requester_name, 'Your contact') ||
            ' submitted a ' || pg_catalog.replace(v_request_type, '_', ' ') ||
            ' request. Please review it.';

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

        IF NEW.approval_status = 'approved' THEN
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

REVOKE ALL ON FUNCTION public.notify_online_party_approval_change()
    FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_notify_online_party_approval_change
    ON public.online_party_request_approvals;
CREATE TRIGGER trg_notify_online_party_approval_change
AFTER INSERT OR UPDATE OF approval_status
ON public.online_party_request_approvals
FOR EACH ROW
EXECUTE FUNCTION public.notify_online_party_approval_change();

CREATE OR REPLACE FUNCTION public.claim_online_party_notifications(
    p_batch_size integer DEFAULT 50
)
RETURNS TABLE (
    id uuid,
    recipient_user_id uuid,
    title text,
    body text,
    data jsonb,
    attempts integer
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
    RETURN QUERY
    WITH picked AS (
        SELECT n.id
          FROM public.online_party_notification_outbox AS n
         WHERE n.status = 'pending'
            OR (
                n.status = 'processing'
                AND n.locked_at < pg_catalog.now() - interval '10 minutes'
            )
         ORDER BY n.created_at
         FOR UPDATE SKIP LOCKED
         LIMIT GREATEST(1, LEAST(COALESCE(p_batch_size, 50), 100))
    )
    UPDATE public.online_party_notification_outbox AS n
       SET status = 'processing',
           attempts = n.attempts + 1,
           locked_at = pg_catalog.now(),
           last_error = NULL
      FROM picked
     WHERE n.id = picked.id
    RETURNING n.id, n.recipient_user_id, n.title, n.body, n.data, n.attempts;
END;
$function$;

REVOKE ALL ON FUNCTION public.claim_online_party_notifications(integer)
    FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.claim_online_party_notifications(integer)
    TO service_role;

COMMIT;

-- Ledger Chat push notifications.
-- Reuses user_fcm_tokens and the existing send-group-notifications Edge Function.

BEGIN;

CREATE TABLE IF NOT EXISTS public.chat_notification_outbox (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    recipient_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    title text NOT NULL,
    body text NOT NULL,
    data jsonb NOT NULL DEFAULT '{}'::jsonb
        CHECK (jsonb_typeof(data) = 'object'),
    dedupe_key text NOT NULL UNIQUE,
    status text NOT NULL DEFAULT 'pending'
        CHECK (status IN ('pending', 'processing', 'sent', 'failed')),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    last_error text,
    created_at timestamptz NOT NULL DEFAULT now(),
    locked_at timestamptz,
    processed_at timestamptz
);

CREATE INDEX IF NOT EXISTS chat_notification_outbox_pending_idx
    ON public.chat_notification_outbox(created_at)
    WHERE status IN ('pending', 'processing');

ALTER TABLE public.chat_notification_outbox ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON TABLE public.chat_notification_outbox
    FROM PUBLIC, anon, authenticated;
GRANT ALL ON TABLE public.chat_notification_outbox TO service_role;

CREATE OR REPLACE FUNCTION public.enqueue_chat_message_notification()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_conversation_type text;
    v_conversation_title text;
    v_sender_name text;
    v_preview text;
    v_title text;
    v_body text;
    v_recipient_id uuid;
    v_message_id uuid;
BEGIN
    SELECT c.conversation_type, c.title
      INTO v_conversation_type, v_conversation_title
      FROM public.chat_conversations AS c
     WHERE c.id = NEW.conversation_id;

    IF NOT FOUND THEN
        RETURN NEW;
    END IF;

    SELECT COALESCE(
        NULLIF(pg_catalog.btrim(u.raw_user_meta_data ->> 'full_name'), ''),
        NULLIF(pg_catalog.btrim(u.raw_user_meta_data ->> 'name'), ''),
        NULLIF(pg_catalog.split_part(COALESCE(u.email, ''), '@', 1), ''),
        'Ledger user'
    )
      INTO v_sender_name
      FROM auth.users AS u
     WHERE u.id = NEW.sender_id;

    v_sender_name := COALESCE(v_sender_name, 'Ledger user');
    v_preview := pg_catalog.left(
        pg_catalog.regexp_replace(pg_catalog.btrim(COALESCE(NEW.body, '')), '\s+', ' ', 'g'),
        140
    );

    IF NEW.attachment_name IS NOT NULL THEN
        IF v_preview = '' THEN
            v_preview := 'PDF: ' || NEW.attachment_name;
        ELSE
            v_preview := v_preview || ' · PDF: ' || NEW.attachment_name;
        END IF;
    END IF;

    v_message_id := COALESCE(NEW.client_message_id, NEW.id);

    IF v_conversation_type = 'direct' THEN
        v_title := v_sender_name;
        v_body := v_preview;
    ELSE
        v_title := COALESCE(NULLIF(pg_catalog.btrim(v_conversation_title), ''), 'Group message');
        v_body := v_sender_name || ': ' || v_preview;
    END IF;

    FOR v_recipient_id IN
        SELECT m.user_id
          FROM public.chat_conversation_members AS m
         WHERE m.conversation_id = NEW.conversation_id
           AND m.user_id <> NEW.sender_id
           AND m.membership_status = 'accepted'
           AND COALESCE(m.joined_at, NEW.created_at) <= NEW.created_at
           AND NOT EXISTS (
               SELECT 1
                 FROM public.chat_hidden_conversations AS h
                WHERE h.user_id = m.user_id
                  AND h.conversation_id = NEW.conversation_id
           )
    LOOP
        INSERT INTO public.chat_notification_outbox (
            recipient_user_id, title, body, data, dedupe_key
        )
        VALUES (
            v_recipient_id,
            v_title,
            v_body,
            pg_catalog.jsonb_strip_nulls(pg_catalog.jsonb_build_object(
                'type', 'chat_message',
                'conversation_id', NEW.conversation_id::text,
                'message_id', v_message_id::text,
                'conversation_type', v_conversation_type
            )),
            'chat:' || v_message_id::text || ':' || v_recipient_id::text
        )
        ON CONFLICT (dedupe_key) DO NOTHING;
    END LOOP;

    RETURN NEW;
END;
$function$;

REVOKE ALL ON FUNCTION public.enqueue_chat_message_notification()
    FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_enqueue_chat_message_notification
    ON public.chat_messages;

CREATE TRIGGER trg_enqueue_chat_message_notification
AFTER INSERT ON public.chat_messages
FOR EACH ROW
EXECUTE FUNCTION public.enqueue_chat_message_notification();

CREATE OR REPLACE FUNCTION public.claim_chat_notifications(p_batch_size integer DEFAULT 50)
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
          FROM public.chat_notification_outbox AS n
         WHERE n.status = 'pending'
            OR (
                n.status = 'processing'
                AND n.locked_at < pg_catalog.now() - interval '10 minutes'
            )
         ORDER BY n.created_at
         FOR UPDATE SKIP LOCKED
         LIMIT GREATEST(1, LEAST(COALESCE(p_batch_size, 50), 100))
    )
    UPDATE public.chat_notification_outbox AS n
       SET status = 'processing',
           attempts = n.attempts + 1,
           locked_at = pg_catalog.now(),
           last_error = NULL
      FROM picked
     WHERE n.id = picked.id
    RETURNING n.id, n.recipient_user_id, n.title, n.body, n.data, n.attempts;
END;
$function$;

REVOKE ALL ON FUNCTION public.claim_chat_notifications(integer)
    FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.claim_chat_notifications(integer)
    TO service_role;

COMMIT;

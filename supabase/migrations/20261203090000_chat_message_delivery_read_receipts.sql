-- Per-message, per-recipient delivery and read receipts for Ledger Chat.
-- Apply after 20261202190000_chat_notifications.sql.

BEGIN;

CREATE TABLE IF NOT EXISTS public.chat_message_receipts (
    message_id uuid NOT NULL REFERENCES public.chat_messages(id) ON DELETE CASCADE,
    recipient_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    delivered_at timestamptz,
    read_at timestamptz,
    PRIMARY KEY (message_id, recipient_user_id),
    CHECK (read_at IS NULL OR delivered_at IS NOT NULL)
);

CREATE INDEX IF NOT EXISTS chat_message_receipts_recipient_unread_idx
    ON public.chat_message_receipts(recipient_user_id, message_id)
    WHERE read_at IS NULL;

ALTER TABLE public.chat_message_receipts ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON TABLE public.chat_message_receipts FROM PUBLIC, anon, authenticated;

CREATE OR REPLACE FUNCTION public.create_chat_message_receipts()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
BEGIN
    INSERT INTO public.chat_message_receipts(message_id, recipient_user_id)
    SELECT NEW.id, m.user_id
      FROM public.chat_conversation_members m
     WHERE m.conversation_id = NEW.conversation_id
       AND m.user_id <> NEW.sender_id
       AND m.membership_status = 'accepted'
       AND COALESCE(m.joined_at, NEW.created_at) <= NEW.created_at
    ON CONFLICT (message_id, recipient_user_id) DO NOTHING;
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION public.create_chat_message_receipts() FROM PUBLIC, anon, authenticated;
DROP TRIGGER IF EXISTS trg_create_chat_message_receipts ON public.chat_messages;
CREATE TRIGGER trg_create_chat_message_receipts
AFTER INSERT ON public.chat_messages
FOR EACH ROW EXECUTE FUNCTION public.create_chat_message_receipts();

CREATE OR REPLACE FUNCTION public.chat_mark_message_delivered(
    p_conversation_id uuid,
    p_message_id uuid
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
DECLARE
    v_me uuid := auth.uid();
    v_message_id uuid;
    v_type text;
    v_peer uuid;
BEGIN
    IF v_me IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;

    SELECT c.conversation_type INTO v_type
      FROM public.chat_conversations c
      JOIN public.chat_conversation_members m
        ON m.conversation_id = c.id AND m.user_id = v_me
     WHERE c.id = p_conversation_id AND m.membership_status = 'accepted';
    IF v_type IS NULL THEN RAISE EXCEPTION 'Conversation access denied'; END IF;

    IF v_type = 'direct' THEN
        SELECT user_id INTO v_peer
          FROM public.chat_conversation_members
         WHERE conversation_id = p_conversation_id AND user_id <> v_me
         LIMIT 1;
        IF EXISTS (
            SELECT 1 FROM public.chat_user_blocks b
             WHERE (b.blocker_id = v_me AND b.blocked_id = v_peer)
                OR (b.blocker_id = v_peer AND b.blocked_id = v_me)
        ) THEN RAISE EXCEPTION 'Messaging is unavailable for this conversation'; END IF;
    END IF;

    SELECT id INTO v_message_id
      FROM public.chat_messages
     WHERE conversation_id = p_conversation_id
       AND (id = p_message_id OR client_message_id = p_message_id)
       AND sender_id <> v_me
     ORDER BY created_at DESC
     LIMIT 1;
    IF v_message_id IS NULL THEN RETURN false; END IF;

    UPDATE public.chat_message_receipts
       SET delivered_at = COALESCE(delivered_at, now())
     WHERE message_id = v_message_id
       AND recipient_user_id = v_me;
    RETURN FOUND;
END;
$$;

CREATE OR REPLACE FUNCTION public.chat_mark_conversation_read(p_conversation_id uuid)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
DECLARE
    v_me uuid := auth.uid();
    v_type text;
    v_peer uuid;
BEGIN
    IF v_me IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;

    SELECT c.conversation_type INTO v_type
      FROM public.chat_conversations c
      JOIN public.chat_conversation_members m
        ON m.conversation_id = c.id AND m.user_id = v_me
     WHERE c.id = p_conversation_id AND m.membership_status = 'accepted';
    IF v_type IS NULL THEN RAISE EXCEPTION 'Conversation access denied'; END IF;

    IF v_type = 'direct' THEN
        SELECT user_id INTO v_peer
          FROM public.chat_conversation_members
         WHERE conversation_id = p_conversation_id AND user_id <> v_me
         LIMIT 1;
        IF EXISTS (
            SELECT 1 FROM public.chat_user_blocks b
             WHERE (b.blocker_id = v_me AND b.blocked_id = v_peer)
                OR (b.blocker_id = v_peer AND b.blocked_id = v_me)
        ) THEN RAISE EXCEPTION 'Messaging is unavailable for this conversation'; END IF;
    END IF;

    UPDATE public.chat_message_receipts r
       SET delivered_at = COALESCE(r.delivered_at, now()),
           read_at = COALESCE(r.read_at, now())
      FROM public.chat_messages m
     WHERE r.message_id = m.id
       AND m.conversation_id = p_conversation_id
       AND m.sender_id <> v_me
       AND r.recipient_user_id = v_me;

    UPDATE public.chat_conversation_members
       SET last_read_at = now()
     WHERE conversation_id = p_conversation_id AND user_id = v_me;
    RETURN true;
END;
$$;

CREATE OR REPLACE FUNCTION public.chat_get_message_receipts(p_conversation_id uuid)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
DECLARE
    v_me uuid := auth.uid();
    v_type text;
    v_peer uuid;
BEGIN
    IF v_me IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;

    SELECT c.conversation_type INTO v_type
      FROM public.chat_conversations c
      JOIN public.chat_conversation_members m
        ON m.conversation_id = c.id AND m.user_id = v_me
     WHERE c.id = p_conversation_id AND m.membership_status = 'accepted';
    IF v_type IS NULL THEN RAISE EXCEPTION 'Conversation access denied'; END IF;

    IF v_type = 'direct' THEN
        SELECT user_id INTO v_peer
          FROM public.chat_conversation_members
         WHERE conversation_id = p_conversation_id AND user_id <> v_me
         LIMIT 1;
        IF EXISTS (
            SELECT 1 FROM public.chat_user_blocks b
             WHERE (b.blocker_id = v_me AND b.blocked_id = v_peer)
                OR (b.blocker_id = v_peer AND b.blocked_id = v_me)
        ) THEN RAISE EXCEPTION 'Messaging is unavailable for this conversation'; END IF;
    END IF;

    RETURN COALESCE((
        SELECT jsonb_agg(jsonb_build_object(
            'message_id', COALESCE(m.client_message_id, m.id),
            'recipient_count', counts.recipient_count,
            'delivered_count', counts.delivered_count,
            'read_count', counts.read_count
        ) ORDER BY m.created_at, m.id)
          FROM public.chat_messages m
          CROSS JOIN LATERAL (
              SELECT COUNT(*)::integer AS recipient_count,
                     COUNT(*) FILTER (WHERE r.delivered_at IS NOT NULL)::integer AS delivered_count,
                     COUNT(*) FILTER (WHERE r.read_at IS NOT NULL)::integer AS read_count
                FROM public.chat_message_receipts r
               WHERE r.message_id = m.id
          ) counts
         WHERE m.conversation_id = p_conversation_id
           AND m.sender_id = v_me
    ), '[]'::jsonb);
END;
$$;

-- Add the idempotent three-argument overload used by the Android offline queue.
-- Keep the two-argument legacy RPC available for older clients.
CREATE OR REPLACE FUNCTION public.chat_send_message(
    p_conversation_id uuid,
    p_body text,
    p_client_message_id uuid
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
DECLARE
    v_me uuid := auth.uid();
    v_type text;
    v_status text;
    v_peer uuid;
    v_peer_status text;
    v_low uuid;
    v_high uuid;
    v_existing public.chat_messages%ROWTYPE;
BEGIN
    IF v_me IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;
    IF p_client_message_id IS NULL THEN RAISE EXCEPTION 'Client message id is required'; END IF;
    IF length(btrim(coalesce(p_body, ''))) NOT BETWEEN 1 AND 4000 THEN
        RAISE EXCEPTION 'Message must be 1-4000 characters';
    END IF;

    SELECT * INTO v_existing
      FROM public.chat_messages
     WHERE sender_id = v_me AND client_message_id = p_client_message_id;
    IF FOUND THEN
        IF v_existing.conversation_id <> p_conversation_id
           OR v_existing.body <> btrim(p_body)
           OR v_existing.attachment_path IS NOT NULL THEN
            RAISE EXCEPTION 'Client message id was already used for a different message';
        END IF;
        RETURN jsonb_build_object('sent', true, 'duplicate', true,
                                  'client_message_id', p_client_message_id);
    END IF;

    SELECT c.conversation_type INTO v_type
      FROM public.chat_conversations c
      JOIN public.chat_conversation_members m
        ON m.conversation_id = c.id AND m.user_id = v_me
     WHERE c.id = p_conversation_id;
    IF v_type IS NULL THEN RAISE EXCEPTION 'Conversation access denied'; END IF;

    IF v_type = 'direct' THEN
        SELECT user_id INTO v_peer
          FROM public.chat_conversation_members
         WHERE conversation_id = p_conversation_id AND user_id <> v_me
         LIMIT 1;
        IF v_peer IS NULL THEN RAISE EXCEPTION 'Conversation membership is inconsistent'; END IF;

        v_low := least(v_me, v_peer);
        v_high := greatest(v_me, v_peer);
        PERFORM pg_advisory_xact_lock(hashtextextended(v_low::text || ':' || v_high::text, 0));
        PERFORM 1 FROM public.chat_conversation_members
         WHERE conversation_id = p_conversation_id AND user_id IN (v_me, v_peer)
         ORDER BY user_id FOR UPDATE;

        SELECT membership_status INTO v_status FROM public.chat_conversation_members
         WHERE conversation_id = p_conversation_id AND user_id = v_me;
        SELECT membership_status INTO v_peer_status FROM public.chat_conversation_members
         WHERE conversation_id = p_conversation_id AND user_id = v_peer;

        IF v_status IS DISTINCT FROM 'accepted' THEN
            RAISE EXCEPTION 'Your direct chat membership is not active';
        END IF;
        IF v_peer_status IS NULL OR v_peer_status = 'declined' THEN
            RAISE EXCEPTION 'The recipient is unavailable for messaging';
        END IF;
        IF EXISTS (
            SELECT 1 FROM public.chat_user_blocks b
             WHERE (b.blocker_id = v_me AND b.blocked_id = v_peer)
                OR (b.blocker_id = v_peer AND b.blocked_id = v_me)
        ) THEN RAISE EXCEPTION 'Messaging is unavailable for this conversation'; END IF;

        IF v_peer_status = 'pending' THEN
            UPDATE public.chat_conversation_members
               SET membership_status = 'accepted', joined_at = now(), last_read_at = NULL,
                   decline_reason = NULL, declined_by = NULL
             WHERE conversation_id = p_conversation_id AND user_id = v_peer;
        END IF;
        DELETE FROM public.chat_hidden_conversations
         WHERE user_id = v_peer AND conversation_id = p_conversation_id;
    ELSE
        SELECT membership_status INTO v_status FROM public.chat_conversation_members
         WHERE conversation_id = p_conversation_id AND user_id = v_me FOR UPDATE;
        IF v_status IS DISTINCT FROM 'accepted' THEN
            RAISE EXCEPTION 'Accept the group invitation before sending messages';
        END IF;
    END IF;

    INSERT INTO public.chat_messages(conversation_id, sender_id, body, client_message_id)
    VALUES (p_conversation_id, v_me, btrim(p_body), p_client_message_id)
    ON CONFLICT (sender_id, client_message_id)
      WHERE client_message_id IS NOT NULL DO NOTHING;

    SELECT * INTO v_existing FROM public.chat_messages
     WHERE sender_id = v_me AND client_message_id = p_client_message_id;
    IF NOT FOUND OR v_existing.conversation_id <> p_conversation_id
       OR v_existing.body <> btrim(p_body) THEN
        RAISE EXCEPTION 'Client message id was already used for a different message';
    END IF;

    UPDATE public.chat_conversations SET updated_at = now()
     WHERE id = p_conversation_id;
    RETURN jsonb_build_object('sent', true, 'duplicate', false,
                              'client_message_id', p_client_message_id);
END;
$$;

REVOKE ALL ON FUNCTION public.chat_mark_message_delivered(uuid, uuid) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.chat_mark_conversation_read(uuid) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.chat_get_message_receipts(uuid) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.chat_send_message(uuid, text, uuid) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.chat_mark_message_delivered(uuid, uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.chat_mark_conversation_read(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.chat_get_message_receipts(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.chat_send_message(uuid, text, uuid) TO authenticated;

COMMIT;

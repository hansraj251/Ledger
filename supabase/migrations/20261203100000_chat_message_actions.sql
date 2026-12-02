-- Message actions: reply, edit, per-user deletion and delete-for-everyone.
-- Apply after 20261203090000_chat_message_delivery_read_receipts.sql.

BEGIN;

ALTER TABLE public.chat_messages
  ADD COLUMN IF NOT EXISTS reply_to_message_id uuid
    REFERENCES public.chat_messages(id) ON DELETE SET NULL,
  ADD COLUMN IF NOT EXISTS edited_at timestamptz,
  ADD COLUMN IF NOT EXISTS deleted_at timestamptz;

CREATE TABLE IF NOT EXISTS public.chat_hidden_messages (
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  message_id uuid NOT NULL REFERENCES public.chat_messages(id) ON DELETE CASCADE,
  hidden_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, message_id)
);
ALTER TABLE public.chat_hidden_messages ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.chat_hidden_messages FROM PUBLIC, anon, authenticated;

CREATE INDEX IF NOT EXISTS chat_messages_reply_to_idx
  ON public.chat_messages(reply_to_message_id) WHERE reply_to_message_id IS NOT NULL;

CREATE OR REPLACE FUNCTION public.chat_send_message(
  p_conversation_id uuid,
  p_body text,
  p_client_message_id uuid,
  p_reply_to_message_id uuid
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
DECLARE
  v_result jsonb;
  v_message_id uuid;
  v_reply_id uuid;
  v_existing_reply uuid;
BEGIN
  v_result := public.chat_send_message(p_conversation_id, p_body, p_client_message_id);

  IF p_reply_to_message_id IS NOT NULL THEN
    SELECT m.id INTO v_reply_id
      FROM public.chat_messages m
     WHERE m.conversation_id = p_conversation_id
       AND (m.id = p_reply_to_message_id OR m.client_message_id = p_reply_to_message_id)
       AND m.deleted_at IS NULL
       AND public.chat_can_read_message(m.conversation_id, m.created_at)
     LIMIT 1;
    IF v_reply_id IS NULL THEN
      RAISE EXCEPTION 'Original message is no longer available';
    END IF;
  END IF;

  SELECT id, reply_to_message_id INTO v_message_id, v_existing_reply
    FROM public.chat_messages
   WHERE sender_id = auth.uid()
     AND client_message_id = p_client_message_id
     AND conversation_id = p_conversation_id
   FOR UPDATE;
  IF v_message_id IS NULL THEN RAISE EXCEPTION 'Message could not be found'; END IF;

  IF v_existing_reply IS NOT NULL AND v_existing_reply IS DISTINCT FROM v_reply_id THEN
    RAISE EXCEPTION 'Client message id was already used for a different reply';
  END IF;
  UPDATE public.chat_messages
     SET reply_to_message_id = v_reply_id
   WHERE id = v_message_id AND reply_to_message_id IS DISTINCT FROM v_reply_id;

  RETURN v_result;
END;
$$;

CREATE OR REPLACE FUNCTION public.chat_edit_message(
  p_conversation_id uuid,
  p_message_id uuid,
  p_body text
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
DECLARE
  v_me uuid := auth.uid();
  v_rows integer;
BEGIN
  IF v_me IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;
  IF length(btrim(coalesce(p_body, ''))) NOT BETWEEN 1 AND 4000 THEN
    RAISE EXCEPTION 'Message must be 1-4000 characters';
  END IF;
  IF NOT public.chat_can_read_message(p_conversation_id, now()) THEN
    RAISE EXCEPTION 'Conversation access denied';
  END IF;

  UPDATE public.chat_messages
     SET body = btrim(p_body), edited_at = now()
   WHERE conversation_id = p_conversation_id
     AND sender_id = v_me
     AND (id = p_message_id OR client_message_id = p_message_id)
     AND deleted_at IS NULL;
  GET DIAGNOSTICS v_rows = ROW_COUNT;
  IF v_rows <> 1 THEN RAISE EXCEPTION 'Only your own available message can be edited'; END IF;
  RETURN true;
END;
$$;

CREATE OR REPLACE FUNCTION public.chat_delete_messages_for_me(
  p_conversation_id uuid,
  p_message_ids uuid[]
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
DECLARE
  v_me uuid := auth.uid();
  v_requested integer;
  v_found integer;
BEGIN
  IF v_me IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;
  IF coalesce(cardinality(p_message_ids), 0) = 0 THEN RETURN true; END IF;
  IF NOT EXISTS (
    SELECT 1 FROM public.chat_conversation_members m
    WHERE m.conversation_id = p_conversation_id
      AND m.user_id = v_me AND m.membership_status = 'accepted'
  ) THEN RAISE EXCEPTION 'Conversation access denied'; END IF;

  SELECT count(DISTINCT x)::integer INTO v_requested FROM unnest(p_message_ids) x;
  SELECT count(DISTINCT m.id)::integer INTO v_found
    FROM public.chat_messages m
   WHERE m.conversation_id = p_conversation_id
     AND (m.id = ANY(p_message_ids) OR m.client_message_id = ANY(p_message_ids));
  IF v_found <> v_requested THEN RAISE EXCEPTION 'One or more messages are unavailable'; END IF;

  INSERT INTO public.chat_hidden_messages(user_id, message_id)
  SELECT v_me, m.id
    FROM public.chat_messages m
   WHERE m.conversation_id = p_conversation_id
     AND (m.id = ANY(p_message_ids) OR m.client_message_id = ANY(p_message_ids))
  ON CONFLICT (user_id, message_id) DO NOTHING;
  RETURN true;
END;
$$;

CREATE OR REPLACE FUNCTION public.chat_delete_messages_for_everyone(
  p_conversation_id uuid,
  p_message_ids uuid[]
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
DECLARE
  v_me uuid := auth.uid();
  v_requested integer;
  v_found integer;
BEGIN
  IF v_me IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;
  IF coalesce(cardinality(p_message_ids), 0) = 0 THEN RETURN true; END IF;
  IF NOT EXISTS (
    SELECT 1 FROM public.chat_conversation_members m
    WHERE m.conversation_id = p_conversation_id
      AND m.user_id = v_me AND m.membership_status = 'accepted'
  ) THEN RAISE EXCEPTION 'Conversation access denied'; END IF;

  SELECT count(DISTINCT x)::integer INTO v_requested FROM unnest(p_message_ids) x;
  SELECT count(DISTINCT m.id)::integer INTO v_found
    FROM public.chat_messages m
   WHERE m.conversation_id = p_conversation_id
     AND m.sender_id = v_me
     AND m.deleted_at IS NULL
     AND (m.id = ANY(p_message_ids) OR m.client_message_id = ANY(p_message_ids));
  IF v_found <> v_requested THEN
    RAISE EXCEPTION 'Delete for everyone is allowed only for your own available messages';
  END IF;

  UPDATE public.chat_messages
     SET body = 'This message was deleted',
         deleted_at = now(),
         edited_at = NULL,
         attachment_path = NULL,
         attachment_name = NULL,
         attachment_size = NULL
   WHERE conversation_id = p_conversation_id
     AND sender_id = v_me
     AND (id = ANY(p_message_ids) OR client_message_id = ANY(p_message_ids));
  RETURN true;
END;
$$;

-- Return the extra message-action fields while retaining the established stable IDs,
-- conversation clear boundary, group join boundary and direct-request behaviour.
CREATE OR REPLACE FUNCTION public.chat_get_messages(p_conversation_id uuid)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
DECLARE
  v_me uuid := auth.uid();
  v_status text;
  v_type text;
  v_peer uuid;
  v_low uuid;
  v_high uuid;
  v_joined_at timestamptz;
  v_cleared_at timestamptz;
  v_result jsonb;
BEGIN
  IF v_me IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;

  SELECT c.conversation_type, m.joined_at, m.membership_status
    INTO v_type, v_joined_at, v_status
    FROM public.chat_conversations c
    JOIN public.chat_conversation_members m
      ON m.conversation_id = c.id AND m.user_id = v_me
   WHERE c.id = p_conversation_id;
  IF v_type IS NULL THEN RAISE EXCEPTION 'Conversation access denied'; END IF;

  IF v_type = 'direct' THEN
    SELECT user_id INTO v_peer FROM public.chat_conversation_members
     WHERE conversation_id = p_conversation_id AND user_id <> v_me LIMIT 1;
    IF v_peer IS NULL THEN RAISE EXCEPTION 'Conversation membership is inconsistent'; END IF;
    v_low := least(v_me, v_peer);
    v_high := greatest(v_me, v_peer);
    PERFORM pg_advisory_xact_lock(hashtextextended(v_low::text || ':' || v_high::text, 0));
    IF EXISTS (
      SELECT 1 FROM public.chat_user_blocks b
       WHERE (b.blocker_id = v_me AND b.blocked_id = v_peer)
          OR (b.blocker_id = v_peer AND b.blocked_id = v_me)
    ) THEN RAISE EXCEPTION 'Messaging is unavailable for this conversation'; END IF;
  END IF;

  SELECT membership_status INTO v_status
    FROM public.chat_conversation_members
   WHERE conversation_id = p_conversation_id AND user_id = v_me
   FOR UPDATE;

  SELECT cleared_at INTO v_cleared_at
    FROM public.chat_cleared_conversations
   WHERE user_id = v_me AND conversation_id = p_conversation_id;

  IF v_status = 'accepted' THEN
    UPDATE public.chat_conversation_members SET last_read_at = now()
     WHERE conversation_id = p_conversation_id AND user_id = v_me;

    SELECT coalesce(jsonb_agg(jsonb_build_object(
      'id', coalesce(m.client_message_id, m.id),
      'sender_id', m.sender_id,
      'body', CASE WHEN m.deleted_at IS NOT NULL THEN 'This message was deleted' ELSE m.body END,
      'created_at', m.created_at,
      'attachment_path', CASE WHEN m.deleted_at IS NULL THEN m.attachment_path ELSE NULL END,
      'attachment_name', CASE WHEN m.deleted_at IS NULL THEN m.attachment_name ELSE NULL END,
      'attachment_size', CASE WHEN m.deleted_at IS NULL THEN m.attachment_size ELSE NULL END,
      'reply_to_message_id', CASE WHEN m.reply_to_message_id IS NULL THEN NULL ELSE coalesce(reply.client_message_id, reply.id)::text END,
      'reply_to_body', CASE
        WHEN m.reply_to_message_id IS NULL THEN NULL
        WHEN reply.id IS NULL THEN 'Original message is unavailable'
        WHEN reply.deleted_at IS NOT NULL THEN 'This message was deleted'
        WHEN EXISTS (SELECT 1 FROM public.chat_hidden_messages h WHERE h.user_id = v_me AND h.message_id = reply.id)
          THEN 'Original message is unavailable'
        ELSE reply.body END,
      'is_deleted', m.deleted_at IS NOT NULL,
      'is_edited', m.edited_at IS NOT NULL
    ) ORDER BY m.created_at, m.id), '[]'::jsonb)
      INTO v_result
      FROM (
        SELECT msg.* FROM public.chat_messages msg
         WHERE msg.conversation_id = p_conversation_id
           AND (v_type <> 'group' OR msg.created_at >= coalesce(v_joined_at, '-infinity'::timestamptz))
           AND msg.created_at > coalesce(v_cleared_at, '-infinity'::timestamptz)
           AND NOT EXISTS (
             SELECT 1 FROM public.chat_hidden_messages h
              WHERE h.user_id = v_me AND h.message_id = msg.id
           )
         ORDER BY msg.created_at DESC, msg.id DESC LIMIT 500
      ) m
      LEFT JOIN public.chat_messages reply ON reply.id = m.reply_to_message_id;
    RETURN v_result;

  ELSIF v_status = 'pending' AND v_type = 'direct' THEN
    SELECT coalesce(jsonb_agg(jsonb_build_object(
      'id', coalesce(first_message.client_message_id, first_message.id),
      'sender_id', first_message.sender_id,
      'body', first_message.body,
      'created_at', first_message.created_at,
      'attachment_path', first_message.attachment_path,
      'attachment_name', first_message.attachment_name,
      'attachment_size', first_message.attachment_size,
      'reply_to_message_id', NULL,
      'reply_to_body', NULL,
      'is_deleted', false,
      'is_edited', first_message.edited_at IS NOT NULL
    )), '[]'::jsonb)
      INTO v_result
      FROM (
        SELECT * FROM public.chat_messages
         WHERE conversation_id = p_conversation_id AND sender_id <> v_me
           AND created_at >= greatest(coalesce(v_joined_at, '-infinity'::timestamptz), coalesce(v_cleared_at, '-infinity'::timestamptz))
           AND deleted_at IS NULL
         ORDER BY created_at, id LIMIT 1
      ) first_message;
    RETURN v_result;
  END IF;

  RAISE EXCEPTION 'Accept the group invitation before viewing messages';
END;
$$;

-- Keep the inbox preview consistent with per-user message deletion and
-- delete-for-everyone. The latest visible message is used for this user.
CREATE OR REPLACE FUNCTION public.chat_get_inbox()
RETURNS jsonb
LANGUAGE sql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
  SELECT coalesce(jsonb_agg(q.row_data ORDER BY q.updated_at DESC), '[]'::jsonb)
  FROM (
    SELECT jsonb_build_object(
      'id', c.id,
      'type', c.conversation_type,
      'title', CASE WHEN c.conversation_type = 'group' THEN c.title
        ELSE coalesce(contact_name.display_name, peer.display_name, 'Unknown user') END,
      'peer_user_id', peer.peer_user_id,
      'is_blocked_by_me', CASE WHEN peer.peer_user_id IS NULL THEN false ELSE EXISTS (
        SELECT 1 FROM public.chat_user_blocks b
         WHERE b.blocker_id = auth.uid() AND b.blocked_id = peer.peer_user_id
      ) END,
      'is_blocked_by_peer', CASE WHEN peer.peer_user_id IS NULL THEN false ELSE EXISTS (
        SELECT 1 FROM public.chat_user_blocks b
         WHERE b.blocker_id = peer.peer_user_id AND b.blocked_id = auth.uid()
      ) END,
      'category', m.category,
      'request_status', m.membership_status,
      'last_message', CASE
        WHEN m.membership_status = 'accepted' OR c.conversation_type = 'direct'
        THEN coalesce((
          SELECT x.body FROM public.chat_messages x
           WHERE x.conversation_id = c.id
             AND ((c.conversation_type = 'direct' AND m.membership_status = 'accepted')
               OR x.created_at >= m.joined_at)
             AND x.created_at > coalesce((
               SELECT cc.cleared_at FROM public.chat_cleared_conversations cc
                WHERE cc.user_id = auth.uid() AND cc.conversation_id = c.id
             ), '-infinity'::timestamptz)
             AND x.deleted_at IS NULL
             AND NOT EXISTS (
               SELECT 1 FROM public.chat_hidden_messages h
                WHERE h.user_id = auth.uid() AND h.message_id = x.id
             )
           ORDER BY x.created_at DESC, x.id DESC LIMIT 1
        ), '')
        ELSE ''
      END,
      'updated_at', c.updated_at
    ) AS row_data,
    c.updated_at
    FROM public.chat_conversation_members m
    JOIN public.chat_conversations c ON c.id = m.conversation_id
    LEFT JOIN LATERAL (
      SELECT pm.user_id AS peer_user_id,
        coalesce(nullif(u.raw_user_meta_data->>'full_name', ''),
                 nullif(u.raw_user_meta_data->>'name', ''),
                 split_part(u.email, '@', 1)) AS display_name
      FROM public.chat_conversation_members pm
      JOIN auth.users u ON u.id = pm.user_id
      WHERE c.conversation_type = 'direct'
        AND pm.conversation_id = c.id
        AND pm.user_id <> auth.uid()
      ORDER BY pm.joined_at
      LIMIT 1
    ) peer ON true
    LEFT JOIN public.chat_contact_names contact_name
      ON contact_name.owner_id = auth.uid()
     AND contact_name.contact_id = peer.peer_user_id
    WHERE m.user_id = auth.uid()
      AND NOT EXISTS (
        SELECT 1 FROM public.chat_hidden_conversations hidden
         WHERE hidden.user_id = auth.uid() AND hidden.conversation_id = c.id
      )
      AND (
        m.membership_status <> 'declined'
        OR (c.conversation_type = 'direct' AND m.decline_reason = 'blocked')
      )
  ) q;
$$;

REVOKE ALL ON FUNCTION public.chat_send_message(uuid, text, uuid, uuid) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.chat_edit_message(uuid, uuid, text) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.chat_delete_messages_for_me(uuid, uuid[]) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.chat_delete_messages_for_everyone(uuid, uuid[]) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.chat_get_messages(uuid) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.chat_get_inbox() FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.chat_send_message(uuid, text, uuid, uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.chat_edit_message(uuid, uuid, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.chat_delete_messages_for_me(uuid, uuid[]) TO authenticated;
GRANT EXECUTE ON FUNCTION public.chat_delete_messages_for_everyone(uuid, uuid[]) TO authenticated;
GRANT EXECUTE ON FUNCTION public.chat_get_messages(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.chat_get_inbox() TO authenticated;

COMMIT;

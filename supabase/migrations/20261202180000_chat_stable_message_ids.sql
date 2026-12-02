-- Keep the local offline message ID stable after server delivery.
-- Apply after 20261201170000_chat_offline_pdf_idempotency.sql.
-- client_message_id is the durable client-generated ID used by the offline queue.
-- Returning it as the API message id lets Room and server rows deduplicate.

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

  SELECT c.conversation_type, m.joined_at
    INTO v_type, v_joined_at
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
      'id', coalesce(recent.client_message_id, recent.id),
      'sender_id', recent.sender_id,
      'body', recent.body,
      'created_at', recent.created_at,
      'attachment_path', recent.attachment_path,
      'attachment_name', recent.attachment_name,
      'attachment_size', recent.attachment_size
    ) ORDER BY recent.created_at, recent.id), '[]'::jsonb)
    INTO v_result
    FROM (
      SELECT * FROM public.chat_messages
      WHERE conversation_id = p_conversation_id
        AND (v_type <> 'group' OR created_at >= coalesce(v_joined_at, '-infinity'::timestamptz))
        AND created_at > coalesce(v_cleared_at, '-infinity'::timestamptz)
      ORDER BY created_at DESC, id DESC
      LIMIT 500
    ) recent;
    RETURN v_result;

  ELSIF v_status = 'pending' AND v_type = 'direct' THEN
    SELECT coalesce(jsonb_agg(jsonb_build_object(
      'id', coalesce(first_message.client_message_id, first_message.id),
      'sender_id', first_message.sender_id,
      'body', first_message.body,
      'created_at', first_message.created_at,
      'attachment_path', first_message.attachment_path,
      'attachment_name', first_message.attachment_name,
      'attachment_size', first_message.attachment_size
    )), '[]'::jsonb)
    INTO v_result
    FROM (
      SELECT id, client_message_id, sender_id, body, created_at,
             attachment_path, attachment_name, attachment_size
      FROM public.chat_messages
      WHERE conversation_id = p_conversation_id
        AND sender_id <> v_me
        AND created_at >= greatest(
          coalesce(v_joined_at, '-infinity'::timestamptz),
          coalesce(v_cleared_at, '-infinity'::timestamptz)
        )
      ORDER BY created_at, id
      LIMIT 1
    ) first_message;
    RETURN v_result;
  END IF;

  RAISE EXCEPTION 'Accept the group invitation before viewing messages';
END;
$$;

REVOKE ALL ON FUNCTION public.chat_get_messages(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.chat_get_messages(uuid) TO authenticated;

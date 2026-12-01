-- Phase 2B-2: idempotent, retry-safe offline PDF delivery.
-- Apply after SUPABASE_CHAT_OFFLINE_IDEMPOTENCY.sql and the existing chat PDF attachment migration.

ALTER TABLE public.chat_messages
    ADD COLUMN IF NOT EXISTS client_message_id uuid;

CREATE UNIQUE INDEX IF NOT EXISTS chat_messages_sender_client_message_id_uidx
    ON public.chat_messages (sender_id, client_message_id)
    WHERE client_message_id IS NOT NULL;

-- WorkManager may retry after the object upload succeeded but before the RPC completed.
-- Permit the authenticated owner to replace only their own valid pending/attached PDF object.
DROP POLICY IF EXISTS chat_attachments_update_own ON storage.objects;
CREATE POLICY chat_attachments_update_own
ON storage.objects
FOR UPDATE
TO authenticated
USING (
  bucket_id = 'chat-attachments'
  AND split_part(name, '/', 2) = auth.uid()::text
  AND split_part(name, '/', 1) ~ '^[0-9a-f-]{36}$'
  AND name ~ '^[0-9a-f-]{36}/[0-9a-f-]{36}/[0-9a-f-]+[.]pdf$'
  AND EXISTS (
    SELECT 1
    FROM public.chat_conversation_members m
    WHERE m.conversation_id = split_part(name, '/', 1)::uuid
      AND m.user_id = auth.uid()
      AND m.membership_status = 'accepted'
  )
)
WITH CHECK (
  bucket_id = 'chat-attachments'
  AND split_part(name, '/', 2) = auth.uid()::text
  AND split_part(name, '/', 1) ~ '^[0-9a-f-]{36}$'
  AND name ~ '^[0-9a-f-]{36}/[0-9a-f-]{36}/[0-9a-f-]+[.]pdf$'
  AND EXISTS (
    SELECT 1
    FROM public.chat_conversation_members m
    WHERE m.conversation_id = split_part(name, '/', 1)::uuid
      AND m.user_id = auth.uid()
      AND m.membership_status = 'accepted'
  )
);

CREATE OR REPLACE FUNCTION public.chat_send_attachment(
  p_conversation_id uuid,
  p_body text,
  p_attachment_path text,
  p_attachment_name text,
  p_attachment_size bigint,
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
  IF v_me IS NULL THEN
    RAISE EXCEPTION 'Authentication required';
  END IF;
  IF p_client_message_id IS NULL THEN
    RAISE EXCEPTION 'Client message id is required';
  END IF;
  IF length(btrim(coalesce(p_body, ''))) NOT BETWEEN 1 AND 4000 THEN
    RAISE EXCEPTION 'Message must be 1-4000 characters';
  END IF;
  IF p_attachment_size IS NULL OR p_attachment_size < 1 OR p_attachment_size > 15728640 THEN
    RAISE EXCEPTION 'PDF attachment must be between 1 byte and 15 MB';
  END IF;
  IF coalesce(p_attachment_name, '') = '' OR length(p_attachment_name) > 180 THEN
    RAISE EXCEPTION 'Invalid attachment file name';
  END IF;
  IF p_attachment_path !~ ('^' || p_conversation_id::text || '/' || v_me::text || '/' || p_client_message_id::text || '[.]pdf$') THEN
    RAISE EXCEPTION 'Invalid attachment storage path';
  END IF;

  SELECT *
    INTO v_existing
  FROM public.chat_messages
  WHERE sender_id = v_me
    AND client_message_id = p_client_message_id;

  IF FOUND THEN
    IF v_existing.conversation_id <> p_conversation_id
       OR v_existing.body <> btrim(p_body)
       OR v_existing.attachment_path <> p_attachment_path
       OR v_existing.attachment_name <> p_attachment_name
       OR v_existing.attachment_size <> p_attachment_size THEN
      RAISE EXCEPTION 'Client message id was already used for a different message';
    END IF;
    RETURN jsonb_build_object(
      'sent', true,
      'duplicate', true,
      'client_message_id', p_client_message_id
    );
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM storage.objects
    WHERE bucket_id = 'chat-attachments'
      AND name = p_attachment_path
  ) THEN
    RAISE EXCEPTION 'PDF attachment upload was not found';
  END IF;

  SELECT c.conversation_type
    INTO v_type
  FROM public.chat_conversations c
  JOIN public.chat_conversation_members m
    ON m.conversation_id = c.id AND m.user_id = v_me
  WHERE c.id = p_conversation_id;

  IF v_type IS NULL THEN
    RAISE EXCEPTION 'Conversation access denied';
  END IF;

  IF v_type = 'direct' THEN
    SELECT user_id INTO v_peer
    FROM public.chat_conversation_members
    WHERE conversation_id = p_conversation_id
      AND user_id <> v_me
    LIMIT 1;

    IF v_peer IS NULL THEN
      RAISE EXCEPTION 'Conversation membership is inconsistent';
    END IF;

    v_low := least(v_me, v_peer);
    v_high := greatest(v_me, v_peer);
    PERFORM pg_advisory_xact_lock(
      hashtextextended(v_low::text || ':' || v_high::text, 0)
    );

    PERFORM 1
    FROM public.chat_conversation_members
    WHERE conversation_id = p_conversation_id
      AND user_id IN (v_me, v_peer)
    ORDER BY user_id
    FOR UPDATE;

    SELECT membership_status INTO v_status
    FROM public.chat_conversation_members
    WHERE conversation_id = p_conversation_id AND user_id = v_me;

    SELECT membership_status INTO v_peer_status
    FROM public.chat_conversation_members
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
    ) THEN
      RAISE EXCEPTION 'Messaging is unavailable for this conversation';
    END IF;

    IF v_peer_status = 'pending' THEN
      UPDATE public.chat_conversation_members
      SET membership_status = 'accepted',
          joined_at = now(),
          last_read_at = NULL,
          decline_reason = NULL,
          declined_by = NULL
      WHERE conversation_id = p_conversation_id AND user_id = v_peer;
    END IF;

    DELETE FROM public.chat_hidden_conversations
    WHERE user_id = v_peer AND conversation_id = p_conversation_id;
  ELSE
    SELECT membership_status INTO v_status
    FROM public.chat_conversation_members
    WHERE conversation_id = p_conversation_id AND user_id = v_me
    FOR UPDATE;

    IF v_status IS DISTINCT FROM 'accepted' THEN
      RAISE EXCEPTION 'Accept the group invitation before sending messages';
    END IF;
  END IF;

  INSERT INTO public.chat_messages(
    conversation_id, sender_id, body,
    attachment_path, attachment_name, attachment_size, client_message_id
  )
  VALUES (
    p_conversation_id, v_me, btrim(p_body),
    p_attachment_path, p_attachment_name, p_attachment_size, p_client_message_id
  )
  ON CONFLICT (sender_id, client_message_id)
    WHERE client_message_id IS NOT NULL
  DO NOTHING;

  UPDATE public.chat_conversations
  SET updated_at = now()
  WHERE id = p_conversation_id;

  RETURN jsonb_build_object(
    'sent', true,
    'duplicate', false,
    'client_message_id', p_client_message_id
  );
END;
$$;

REVOKE ALL ON FUNCTION public.chat_send_attachment(uuid, text, text, text, bigint, uuid)
FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.chat_send_attachment(uuid, text, text, text, bigint, uuid)
TO authenticated;

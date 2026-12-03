-- Conversation-wide disappearing messages and per-message timers.
-- Default retention is two years. Individual message timers may be 1 minute..24 hours.
-- Apply after 20261203220000_chat_message_reactions.sql.

BEGIN;

ALTER TABLE public.chat_conversations
  ADD COLUMN IF NOT EXISTS disappearing_duration text NOT NULL DEFAULT '2_years';

DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint
     WHERE conname = 'chat_conversations_disappearing_duration_check'
       AND conrelid = 'public.chat_conversations'::regclass
  ) THEN
    ALTER TABLE public.chat_conversations
      ADD CONSTRAINT chat_conversations_disappearing_duration_check
      CHECK (disappearing_duration IN ('24_hours', '7_days', '90_days', '2_years'));
  END IF;
END $$;

ALTER TABLE public.chat_messages
  ADD COLUMN IF NOT EXISTS timer_duration_seconds integer,
  ADD COLUMN IF NOT EXISTS expires_at timestamptz;

DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint
     WHERE conname = 'chat_messages_timer_duration_check'
       AND conrelid = 'public.chat_messages'::regclass
  ) THEN
    ALTER TABLE public.chat_messages
      ADD CONSTRAINT chat_messages_timer_duration_check
      CHECK (timer_duration_seconds IS NULL OR timer_duration_seconds BETWEEN 60 AND 86400);
  END IF;
END $$;

-- Existing messages inherit the default two-year retention from their original created_at.
UPDATE public.chat_messages
   SET expires_at = created_at + interval '2 years'
 WHERE expires_at IS NULL;

ALTER TABLE public.chat_messages
  ALTER COLUMN expires_at SET NOT NULL;

CREATE INDEX IF NOT EXISTS chat_messages_expires_at_idx
  ON public.chat_messages(expires_at);
CREATE INDEX IF NOT EXISTS chat_messages_conversation_expires_idx
  ON public.chat_messages(conversation_id, expires_at);

-- Keep an idempotency tombstone after permanent deletion so an offline retry
-- cannot recreate a message that has already expired.
CREATE TABLE IF NOT EXISTS public.chat_expired_message_ids (
  sender_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  client_message_id uuid NOT NULL,
  conversation_id uuid NOT NULL,
  expired_at timestamptz NOT NULL,
  PRIMARY KEY (sender_id, client_message_id)
);
ALTER TABLE public.chat_expired_message_ids ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.chat_expired_message_ids FROM PUBLIC, anon, authenticated;

CREATE OR REPLACE FUNCTION public.chat_prevent_expired_message_resend()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public
AS $$
BEGIN
  IF NEW.client_message_id IS NOT NULL AND EXISTS (
    SELECT 1 FROM public.chat_expired_message_ids t
     WHERE t.sender_id = NEW.sender_id
       AND t.client_message_id = NEW.client_message_id
  ) THEN
    RAISE EXCEPTION 'This message has expired and cannot be resent';
  END IF;
  RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION public.chat_prevent_expired_message_resend() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS chat_messages_prevent_expired_resend ON public.chat_messages;
CREATE TRIGGER chat_messages_prevent_expired_resend
BEFORE INSERT ON public.chat_messages
FOR EACH ROW
EXECUTE FUNCTION public.chat_prevent_expired_message_resend();

CREATE OR REPLACE FUNCTION public.chat_retention_interval(p_duration text)
RETURNS interval
LANGUAGE sql
IMMUTABLE
SET search_path = pg_catalog
AS $$
  SELECT CASE p_duration
    WHEN '24_hours' THEN interval '24 hours'
    WHEN '7_days' THEN interval '7 days'
    WHEN '90_days' THEN interval '90 days'
    ELSE interval '2 years'
  END;
$$;

CREATE OR REPLACE FUNCTION public.chat_set_message_expiry()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public
AS $$
DECLARE
  v_duration text;
  v_retention_expiry timestamptz;
  v_timer_expiry timestamptz;
BEGIN
  SELECT disappearing_duration
    INTO v_duration
    FROM public.chat_conversations
   WHERE id = NEW.conversation_id;

  IF v_duration IS NULL THEN
    RAISE EXCEPTION 'Conversation not found for message expiry';
  END IF;

  v_retention_expiry := NEW.created_at + public.chat_retention_interval(v_duration);
  v_timer_expiry := CASE
    WHEN NEW.timer_duration_seconds IS NULL THEN 'infinity'::timestamptz
    ELSE NEW.created_at + make_interval(secs => NEW.timer_duration_seconds)
  END;

  NEW.expires_at := least(v_retention_expiry, v_timer_expiry);
  RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS chat_messages_set_expiry ON public.chat_messages;
CREATE TRIGGER chat_messages_set_expiry
BEFORE INSERT OR UPDATE OF conversation_id, created_at, timer_duration_seconds
ON public.chat_messages
FOR EACH ROW
EXECUTE FUNCTION public.chat_set_message_expiry();

REVOKE ALL ON FUNCTION public.chat_set_message_expiry() FROM PUBLIC, anon, authenticated;

CREATE OR REPLACE FUNCTION public.chat_get_disappearing_duration(p_conversation_id uuid)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
DECLARE
  v_me uuid := auth.uid();
  v_type text;
  v_owner uuid;
  v_duration text;
  v_status text;
BEGIN
  IF v_me IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;

  SELECT c.conversation_type, c.created_by, c.disappearing_duration, m.membership_status
    INTO v_type, v_owner, v_duration, v_status
    FROM public.chat_conversations c
    JOIN public.chat_conversation_members m
      ON m.conversation_id = c.id AND m.user_id = v_me
   WHERE c.id = p_conversation_id;

  IF v_type IS NULL OR v_status IS DISTINCT FROM 'accepted' THEN
    RAISE EXCEPTION 'Conversation access denied';
  END IF;

  RETURN jsonb_build_object(
    'duration', v_duration,
    'can_change', (v_type = 'direct' OR v_owner = v_me)
  );
END;
$$;

CREATE OR REPLACE FUNCTION public.chat_set_disappearing_duration(
  p_conversation_id uuid,
  p_duration text
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
DECLARE
  v_me uuid := auth.uid();
  v_type text;
  v_owner uuid;
  v_status text;
BEGIN
  IF v_me IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;
  IF p_duration NOT IN ('24_hours', '7_days', '90_days', '2_years') THEN
    RAISE EXCEPTION 'Invalid disappearing-message duration';
  END IF;

  SELECT c.conversation_type, c.created_by, m.membership_status
    INTO v_type, v_owner, v_status
    FROM public.chat_conversations c
    JOIN public.chat_conversation_members m
      ON m.conversation_id = c.id AND m.user_id = v_me
   WHERE c.id = p_conversation_id
   FOR UPDATE OF c;

  IF v_type IS NULL OR v_status IS DISTINCT FROM 'accepted' THEN
    RAISE EXCEPTION 'Conversation access denied';
  END IF;
  IF v_type = 'group' AND v_owner IS DISTINCT FROM v_me THEN
    RAISE EXCEPTION 'Only the group owner can change disappearing-message settings';
  END IF;

  UPDATE public.chat_conversations
     SET disappearing_duration = p_duration,
         updated_at = now()
   WHERE id = p_conversation_id;

  -- Apply the newly selected retention to all messages that have not already expired.
  -- Never extend an already-expired message; it remains eligible for permanent cleanup.
  UPDATE public.chat_messages m
     SET expires_at = least(
       m.created_at + public.chat_retention_interval(p_duration),
       CASE
         WHEN m.timer_duration_seconds IS NULL THEN 'infinity'::timestamptz
         ELSE m.created_at + make_interval(secs => m.timer_duration_seconds)
       END
     )
   WHERE m.conversation_id = p_conversation_id
     AND m.expires_at > now();

  RETURN true;
END;
$$;

-- Add a timer argument while retaining old RPC overloads for already-installed clients.
CREATE OR REPLACE FUNCTION public.chat_send_message(
  p_conversation_id uuid,
  p_body text,
  p_client_message_id uuid,
  p_reply_to_message_id uuid,
  p_timer_duration_seconds integer
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
DECLARE
  v_result jsonb;
  v_existing_timer integer;
BEGIN
  IF p_timer_duration_seconds IS NOT NULL
     AND p_timer_duration_seconds NOT BETWEEN 60 AND 86400 THEN
    RAISE EXCEPTION 'Message timer must be between 1 minute and 24 hours';
  END IF;

  v_result := public.chat_send_message(
    p_conversation_id, p_body, p_client_message_id, p_reply_to_message_id
  );

  IF coalesce((v_result->>'duplicate')::boolean, false) THEN
    SELECT timer_duration_seconds INTO v_existing_timer
      FROM public.chat_messages
     WHERE sender_id = auth.uid()
       AND client_message_id = p_client_message_id
       AND conversation_id = p_conversation_id;
    IF v_existing_timer IS DISTINCT FROM p_timer_duration_seconds THEN
      RAISE EXCEPTION 'Client message id was already used with a different timer';
    END IF;
  ELSE
    UPDATE public.chat_messages
       SET timer_duration_seconds = p_timer_duration_seconds
     WHERE sender_id = auth.uid()
       AND client_message_id = p_client_message_id
       AND conversation_id = p_conversation_id;
  END IF;

  RETURN v_result;
END;
$$;

CREATE OR REPLACE FUNCTION public.chat_send_attachment(
  p_conversation_id uuid,
  p_body text,
  p_attachment_path text,
  p_attachment_name text,
  p_attachment_size bigint,
  p_client_message_id uuid,
  p_timer_duration_seconds integer
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
DECLARE
  v_result jsonb;
  v_existing_timer integer;
BEGIN
  IF p_timer_duration_seconds IS NOT NULL
     AND p_timer_duration_seconds NOT BETWEEN 60 AND 86400 THEN
    RAISE EXCEPTION 'Message timer must be between 1 minute and 24 hours';
  END IF;

  v_result := public.chat_send_attachment(
    p_conversation_id, p_body, p_attachment_path, p_attachment_name,
    p_attachment_size, p_client_message_id
  );

  IF coalesce((v_result->>'duplicate')::boolean, false) THEN
    SELECT timer_duration_seconds INTO v_existing_timer
      FROM public.chat_messages
     WHERE sender_id = auth.uid()
       AND client_message_id = p_client_message_id
       AND conversation_id = p_conversation_id;
    IF v_existing_timer IS DISTINCT FROM p_timer_duration_seconds THEN
      RAISE EXCEPTION 'Client message id was already used with a different timer';
    END IF;
  ELSE
    UPDATE public.chat_messages
       SET timer_duration_seconds = p_timer_duration_seconds
     WHERE sender_id = auth.uid()
       AND client_message_id = p_client_message_id
       AND conversation_id = p_conversation_id;
  END IF;

  RETURN v_result;
END;
$$;

-- Respect per-user clear timestamps in both RPC and direct table reads.
create or replace function public.chat_can_read_message(
  p_conversation_id uuid,
  p_message_created_at timestamptz
)
returns boolean
language plpgsql
stable
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_type text;
  v_joined_at timestamptz;
  v_status text;
  v_cleared_at timestamptz;
begin
  if v_me is null or p_conversation_id is null or p_message_created_at is null then
    return false;
  end if;
  select c.conversation_type, m.joined_at, m.membership_status
    into v_type, v_joined_at, v_status
  from public.chat_conversations c
  join public.chat_conversation_members m
    on m.conversation_id = c.id and m.user_id = v_me
  where c.id = p_conversation_id;
  if v_status is distinct from 'accepted' then return false; end if;

  select cleared_at into v_cleared_at
  from public.chat_cleared_conversations
  where user_id = v_me and conversation_id = p_conversation_id;
  if v_cleared_at is not null and p_message_created_at <= v_cleared_at then return false; end if;

  if exists (
    select 1
      from public.chat_messages expired_message
     where expired_message.conversation_id = p_conversation_id
       and expired_message.created_at = p_message_created_at
       and expired_message.expires_at <= now()
  ) then
    return false;
  end if;

  if v_type = 'group' then
    return v_joined_at is not null and p_message_created_at >= v_joined_at;
  elsif v_type = 'direct' then
    return not exists (
      select 1 from public.chat_conversation_members peer
      join public.chat_user_blocks b
        on (b.blocker_id = v_me and b.blocked_id = peer.user_id)
        or (b.blocker_id = peer.user_id and b.blocked_id = v_me)
      where peer.conversation_id = p_conversation_id and peer.user_id <> v_me
    );
  end if;
  return false;
end;
$$;

REVOKE ALL ON FUNCTION public.chat_get_disappearing_duration(uuid) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.chat_set_disappearing_duration(uuid, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.chat_send_message(uuid, text, uuid, uuid, integer) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.chat_send_attachment(uuid, text, text, text, bigint, uuid, integer) FROM PUBLIC, anon, authenticated;

GRANT EXECUTE ON FUNCTION public.chat_get_disappearing_duration(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.chat_set_disappearing_duration(uuid, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.chat_send_message(uuid, text, uuid, uuid, integer) TO authenticated;
GRANT EXECUTE ON FUNCTION public.chat_send_attachment(uuid, text, text, text, bigint, uuid, integer) TO authenticated;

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
        WHEN reply.expires_at <= now() THEN 'Original message is unavailable'
        WHEN EXISTS (SELECT 1 FROM public.chat_hidden_messages h WHERE h.user_id = v_me AND h.message_id = reply.id)
          THEN 'Original message is unavailable'
        ELSE reply.body END,
      'is_deleted', m.deleted_at IS NOT NULL,
      'is_edited', m.edited_at IS NOT NULL,
      'timer_duration_seconds', m.timer_duration_seconds,
      'expires_at', m.expires_at
    ) ORDER BY m.created_at, m.id), '[]'::jsonb)
      INTO v_result
      FROM (
        SELECT msg.* FROM public.chat_messages msg
         WHERE msg.conversation_id = p_conversation_id
           AND (v_type <> 'group' OR msg.created_at >= coalesce(v_joined_at, '-infinity'::timestamptz))
           AND msg.created_at > coalesce(v_cleared_at, '-infinity'::timestamptz)
           AND msg.expires_at > now()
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
      'is_edited', first_message.edited_at IS NOT NULL,
      'timer_duration_seconds', first_message.timer_duration_seconds,
      'expires_at', first_message.expires_at
    )), '[]'::jsonb)
      INTO v_result
      FROM (
        SELECT * FROM public.chat_messages
         WHERE conversation_id = p_conversation_id AND sender_id <> v_me
           AND created_at >= greatest(coalesce(v_joined_at, '-infinity'::timestamptz), coalesce(v_cleared_at, '-infinity'::timestamptz))
           AND deleted_at IS NULL
           AND expires_at > now()
         ORDER BY created_at, id LIMIT 1
      ) first_message;
    RETURN v_result;
  END IF;

  RAISE EXCEPTION 'Accept the group invitation before viewing messages';
END;
$$;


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
             AND x.expires_at > now()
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


CREATE TABLE IF NOT EXISTS public.chat_expired_attachment_cleanup (
  path text PRIMARY KEY,
  queued_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE public.chat_expired_attachment_cleanup ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.chat_expired_attachment_cleanup FROM PUBLIC, anon, authenticated;
GRANT SELECT, DELETE ON public.chat_expired_attachment_cleanup TO service_role;

CREATE OR REPLACE FUNCTION public.chat_cleanup_expired_messages(p_batch_size integer DEFAULT 500)
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
DECLARE
  v_deleted integer := 0;
BEGIN
  IF auth.role() IS DISTINCT FROM 'service_role' THEN
    RAISE EXCEPTION 'Service role required';
  END IF;

  WITH expired AS MATERIALIZED (
    SELECT id, sender_id, client_message_id, conversation_id, expires_at, attachment_path
      FROM public.chat_messages
     WHERE expires_at <= now()
     ORDER BY expires_at, id
     LIMIT greatest(1, least(coalesce(p_batch_size, 500), 1000))
     FOR UPDATE SKIP LOCKED
  ),
  tombstones AS (
    INSERT INTO public.chat_expired_message_ids(
      sender_id, client_message_id, conversation_id, expired_at
    )
    SELECT sender_id, client_message_id, conversation_id, expires_at
      FROM expired
     WHERE client_message_id IS NOT NULL
    ON CONFLICT (sender_id, client_message_id) DO NOTHING
    RETURNING client_message_id
  ),
  queued AS (
    INSERT INTO public.chat_expired_attachment_cleanup(path)
    SELECT DISTINCT expired.attachment_path
      FROM expired
     WHERE expired.attachment_path IS NOT NULL
    ON CONFLICT (path) DO NOTHING
    RETURNING path
  ),
  deleted AS (
    DELETE FROM public.chat_messages m
     USING expired e
     WHERE m.id = e.id
       AND (SELECT count(*) FROM tombstones) >= 0
       AND (SELECT count(*) FROM queued) >= 0
    RETURNING m.id
  )
  SELECT count(*) INTO v_deleted FROM deleted;

  RETURN v_deleted;
END;
$$;

REVOKE ALL ON FUNCTION public.chat_cleanup_expired_messages(integer) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.chat_cleanup_expired_messages(integer) TO service_role;

COMMIT;

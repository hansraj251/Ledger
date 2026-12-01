-- Phase 2B-1: idempotent text-message delivery.
-- Run once in Supabase SQL Editor. Existing two-argument RPC remains unchanged for older app versions.

ALTER TABLE public.chat_messages
    ADD COLUMN IF NOT EXISTS client_message_id uuid;

CREATE UNIQUE INDEX IF NOT EXISTS chat_messages_sender_client_message_id_uidx
    ON public.chat_messages (sender_id, client_message_id)
    WHERE client_message_id IS NOT NULL;

CREATE OR REPLACE FUNCTION public.chat_send_message(
    p_conversation_id uuid,
    p_body text,
    p_client_message_id uuid
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'pg_catalog', 'auth', 'public'
AS $function$
declare
  v_me uuid := auth.uid();
  v_type text;
  v_status text;
  v_peer uuid;
  v_peer_status text;
  v_low uuid;
  v_high uuid;
  v_inserted integer;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if p_client_message_id is null then raise exception 'Client message id is required'; end if;
  if length(btrim(coalesce(p_body, ''))) not between 1 and 4000 then
    raise exception 'Message must be 1-4000 characters';
  end if;

  select c.conversation_type into v_type
  from public.chat_conversations c
  join public.chat_conversation_members m on m.conversation_id = c.id and m.user_id = v_me
  where c.id = p_conversation_id;
  if v_type is null then raise exception 'Conversation access denied'; end if;

  if v_type = 'direct' then
    select user_id into v_peer from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id <> v_me limit 1;
    if v_peer is null then raise exception 'Conversation membership is inconsistent'; end if;
    v_low := least(v_me, v_peer); v_high := greatest(v_me, v_peer);
    perform pg_advisory_xact_lock(hashtextextended(v_low::text || ':' || v_high::text, 0));
    perform 1 from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id in (v_me, v_peer)
    order by user_id for update;
    select membership_status into v_status from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id = v_me;
    select membership_status into v_peer_status from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id = v_peer;
    if v_status is distinct from 'accepted' then raise exception 'Your direct chat membership is not active'; end if;
    if v_peer_status is null or v_peer_status = 'declined' then raise exception 'The recipient is unavailable for messaging'; end if;
    if exists (select 1 from public.chat_user_blocks b
      where (b.blocker_id = v_me and b.blocked_id = v_peer)
         or (b.blocker_id = v_peer and b.blocked_id = v_me)) then
      raise exception 'Messaging is unavailable for this conversation';
    end if;
    if v_peer_status = 'pending' then
      update public.chat_conversation_members set membership_status = 'accepted', joined_at = now(),
        last_read_at = null, decline_reason = null, declined_by = null
      where conversation_id = p_conversation_id and user_id = v_peer;
    end if;
    delete from public.chat_hidden_conversations where user_id = v_peer and conversation_id = p_conversation_id;
  else
    select membership_status into v_status from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id = v_me for update;
    if v_status is distinct from 'accepted' then raise exception 'Accept the group invitation before sending messages'; end if;
  end if;

  insert into public.chat_messages(conversation_id, sender_id, body, client_message_id)
  values (p_conversation_id, v_me, btrim(p_body), p_client_message_id)
  on conflict (sender_id, client_message_id) where client_message_id is not null do nothing;
  get diagnostics v_inserted = row_count;

  if v_inserted = 1 then
    update public.chat_conversations set updated_at = now() where id = p_conversation_id;
  end if;
  return jsonb_build_object('sent', true, 'duplicate', v_inserted = 0, 'client_message_id', p_client_message_id);
end;
$function$;

REVOKE ALL ON FUNCTION public.chat_send_message(uuid, text, uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.chat_send_message(uuid, text, uuid) TO authenticated;

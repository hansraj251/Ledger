-- Ensure a direct message is delivered to the recipient's Chat inbox even when
-- the recipient has not saved the sender as a private contact.
-- This does not create a contact-name row; contact labels remain per-user/private.

-- Repair legacy direct conversations created before the no-Accept direct-add flow.
-- Only fill missing participants / pending memberships when no block or explicit
-- decline exists. Explicitly declined conversations are intentionally preserved.
insert into public.chat_conversation_members(
  conversation_id, user_id, membership_status, category, joined_at
)
select dp.conversation_id, participant.user_id, 'accepted', 'personal', now()
from public.chat_direct_pairs dp
join public.chat_conversations c
  on c.id = dp.conversation_id and c.conversation_type = 'direct'
cross join lateral (values (dp.user_low), (dp.user_high)) as participant(user_id)
where not exists (
  select 1 from public.chat_conversation_members existing
  where existing.conversation_id = dp.conversation_id
    and existing.user_id = participant.user_id
)
and not exists (
  select 1 from public.chat_user_blocks b
  where (b.blocker_id = participant.user_id
         and b.blocked_id = case when participant.user_id = dp.user_low then dp.user_high else dp.user_low end)
     or (b.blocked_id = participant.user_id
         and b.blocker_id = case when participant.user_id = dp.user_low then dp.user_high else dp.user_low end)
)
on conflict (conversation_id, user_id) do nothing;

-- The app's direct-chat model no longer requires recipient-side Accept.
-- Upgrade old pending direct memberships, but never override an explicit decline
-- or an active block.
update public.chat_conversation_members m
set membership_status = 'accepted',
    joined_at = coalesce(m.joined_at, now()),
    last_read_at = null,
    decline_reason = null,
    declined_by = null
from public.chat_conversations c
where c.id = m.conversation_id
  and c.conversation_type = 'direct'
  and m.membership_status = 'pending'
  and not exists (
    select 1
    from public.chat_conversation_members peer
    where peer.conversation_id = m.conversation_id
      and peer.user_id <> m.user_id
      and peer.membership_status = 'declined'
  )
  and not exists (
    select 1
    from public.chat_conversation_members peer
    join public.chat_user_blocks b
      on (b.blocker_id = m.user_id and b.blocked_id = peer.user_id)
      or (b.blocker_id = peer.user_id and b.blocked_id = m.user_id)
    where peer.conversation_id = m.conversation_id
      and peer.user_id <> m.user_id
  );

-- A newly sent direct message re-surfaces a conversation hidden by the recipient's
-- earlier Delete Contact action. Clear Chat remains respected via cleared_at:
-- only messages sent after that timestamp are shown in the inbox/history.
create or replace function public.chat_send_message(
  p_conversation_id uuid,
  p_body text
)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_type text;
  v_status text;
  v_peer uuid;
  v_peer_status text;
  v_low uuid;
  v_high uuid;
begin
  if v_me is null then
    raise exception 'Authentication required';
  end if;
  if length(btrim(coalesce(p_body, ''))) not between 1 and 4000 then
    raise exception 'Message must be 1-4000 characters';
  end if;

  select c.conversation_type
    into v_type
  from public.chat_conversations c
  join public.chat_conversation_members m
    on m.conversation_id = c.id and m.user_id = v_me
  where c.id = p_conversation_id;

  if v_type is null then
    raise exception 'Conversation access denied';
  end if;

  if v_type = 'direct' then
    select user_id into v_peer
    from public.chat_conversation_members
    where conversation_id = p_conversation_id
      and user_id <> v_me
    limit 1;

    if v_peer is null then
      raise exception 'Conversation membership is inconsistent';
    end if;

    v_low := least(v_me, v_peer);
    v_high := greatest(v_me, v_peer);
    perform pg_advisory_xact_lock(
      hashtextextended(v_low::text || ':' || v_high::text, 0)
    );

    perform 1
    from public.chat_conversation_members
    where conversation_id = p_conversation_id
      and user_id in (v_me, v_peer)
    order by user_id
    for update;

    select membership_status into v_status
    from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id = v_me;

    select membership_status into v_peer_status
    from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id = v_peer;

    if v_status is distinct from 'accepted' then
      raise exception 'Your direct chat membership is not active';
    end if;
    if v_peer_status is null or v_peer_status = 'declined' then
      raise exception 'The recipient is unavailable for messaging';
    end if;
    if exists (
      select 1 from public.chat_user_blocks b
      where (b.blocker_id = v_me and b.blocked_id = v_peer)
         or (b.blocker_id = v_peer and b.blocked_id = v_me)
    ) then
      raise exception 'Messaging is unavailable for this conversation';
    end if;

    -- Direct chats are mutual immediately; no recipient Accept step is needed.
    if v_peer_status = 'pending' then
      update public.chat_conversation_members
      set membership_status = 'accepted',
          joined_at = now(),
          last_read_at = null,
          decline_reason = null,
          declined_by = null
      where conversation_id = p_conversation_id and user_id = v_peer;
    end if;

    -- If the recipient previously hid this direct chat, a fresh incoming message
    -- makes it visible again without requiring them to add the sender as a contact.
    delete from public.chat_hidden_conversations
    where user_id = v_peer and conversation_id = p_conversation_id;
  else
    select membership_status into v_status
    from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id = v_me
    for update;

    if v_status is distinct from 'accepted' then
      raise exception 'Accept the group invitation before sending messages';
    end if;
  end if;

  insert into public.chat_messages(conversation_id, sender_id, body)
  values (p_conversation_id, v_me, btrim(p_body));

  update public.chat_conversations
  set updated_at = now()
  where id = p_conversation_id;

  return jsonb_build_object('sent', true);
end;
$$;

revoke all on function public.chat_send_message(uuid, text)
  from public, anon, authenticated;
grant execute on function public.chat_send_message(uuid, text)
  to authenticated;

-- Keep the existing inbox RPC: it already enumerates conversation memberships,
-- not private contact-name rows. Realtime + client polling refreshes the receiver.

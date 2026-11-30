-- Per-user contact labels and profile controls for direct conversations.
-- Blocked direct conversations remain visible in the inbox; blocking still
-- prevents chat operations through the existing block-aware RPC checks.

create table if not exists public.chat_contact_names (
  owner_id uuid not null references auth.users(id) on delete cascade,
  contact_id uuid not null references auth.users(id) on delete cascade,
  display_name text not null check (length(btrim(display_name)) between 1 and 60),
  updated_at timestamptz not null default now(),
  primary key (owner_id, contact_id),
  check (owner_id <> contact_id)
);

alter table public.chat_contact_names enable row level security;
revoke all on public.chat_contact_names from public, anon, authenticated;

create or replace function public.chat_set_contact_name(p_user_id uuid, p_name text)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_name text := btrim(coalesce(p_name, ''));
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if p_user_id is null or p_user_id = v_me then raise exception 'Invalid contact'; end if;
  if not exists (
    select 1 from public.chat_direct_pairs p
    where p.user_low = least(v_me, p_user_id)
      and p.user_high = greatest(v_me, p_user_id)
  ) then
    raise exception 'Add this person to Chat before saving a contact name';
  end if;

  if v_name = '' then
    delete from public.chat_contact_names
    where owner_id = v_me and contact_id = p_user_id;
  else
    if length(v_name) > 60 then raise exception 'Name must be 60 characters or fewer'; end if;
    insert into public.chat_contact_names(owner_id, contact_id, display_name, updated_at)
    values(v_me, p_user_id, v_name, now())
    on conflict (owner_id, contact_id) do update
      set display_name = excluded.display_name, updated_at = now();
  end if;
  return true;
end;
$$;

revoke all on function public.chat_set_contact_name(uuid, text) from public, anon, authenticated;
grant execute on function public.chat_set_contact_name(uuid, text) to authenticated;

-- Keep previously exchanged messages readable after a block. Sending remains
-- blocked by chat_send_message(); this function only removes the read denial.
create or replace function public.chat_get_messages(p_conversation_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_status text;
  v_type text;
  v_peer uuid;
  v_low uuid;
  v_high uuid;
  v_joined_at timestamptz;
  v_result jsonb;
begin
  if v_me is null then raise exception 'Authentication required'; end if;

  select c.conversation_type, m.joined_at
    into v_type, v_joined_at
  from public.chat_conversations c
  join public.chat_conversation_members m
    on m.conversation_id = c.id and m.user_id = v_me
  where c.id = p_conversation_id;

  if v_type is null then raise exception 'Conversation access denied'; end if;

  if v_type = 'direct' then
    select user_id into v_peer
    from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id <> v_me
    limit 1;
    if v_peer is null then raise exception 'Conversation membership is inconsistent'; end if;
    v_low := least(v_me, v_peer);
    v_high := greatest(v_me, v_peer);
    perform pg_advisory_xact_lock(hashtextextended(v_low::text || ':' || v_high::text, 0));
  end if;

  select membership_status into v_status
  from public.chat_conversation_members
  where conversation_id = p_conversation_id and user_id = v_me
  for update;

  if v_status = 'accepted' then
    update public.chat_conversation_members set last_read_at = now()
    where conversation_id = p_conversation_id and user_id = v_me;
    select coalesce(jsonb_agg(jsonb_build_object(
      'id', recent.id,
      'sender_id', recent.sender_id,
      'body', recent.body,
      'created_at', recent.created_at
    ) order by recent.created_at, recent.id), '[]'::jsonb)
    into v_result
    from (
      select * from public.chat_messages
      where conversation_id = p_conversation_id
        and (v_type <> 'group' or created_at >= coalesce(v_joined_at, '-infinity'::timestamptz))
      order by created_at desc, id desc
      limit 500
    ) recent;
    return v_result;
  elsif v_status = 'pending' and v_type = 'direct' then
    select coalesce(jsonb_agg(jsonb_build_object(
      'id', first_message.id,
      'sender_id', first_message.sender_id,
      'body', first_message.body,
      'created_at', first_message.created_at
    )), '[]'::jsonb)
    into v_result
    from (
      select id, sender_id, body, created_at
      from public.chat_messages
      where conversation_id = p_conversation_id
        and sender_id <> v_me
        and created_at >= v_joined_at
      order by created_at, id
      limit 1
    ) first_message;
    return v_result;
  end if;

  raise exception 'Accept the group invitation before viewing messages';
end;
$$;

-- Keep every direct conversation in the inbox, including chats whose peer is
-- blocked. A local contact name takes precedence over the account profile name.
create or replace function public.chat_get_inbox()
returns jsonb
language sql
security definer
set search_path = pg_catalog, auth, public
as $$
  select coalesce(jsonb_agg(q.row_data order by q.updated_at desc), '[]'::jsonb)
  from (
    select
      jsonb_build_object(
        'id', c.id,
        'type', c.conversation_type,
        'title', case when c.conversation_type = 'group' then c.title
          else coalesce(contact_name.display_name, peer.display_name, 'Unknown user') end,
        'peer_user_id', peer.peer_user_id,
        'is_blocked_by_me', case when peer.peer_user_id is null then false else exists (
          select 1 from public.chat_user_blocks b
          where b.blocker_id = auth.uid() and b.blocked_id = peer.peer_user_id
        ) end,
        'is_blocked_by_peer', case when peer.peer_user_id is null then false else exists (
          select 1 from public.chat_user_blocks b
          where b.blocker_id = peer.peer_user_id and b.blocked_id = auth.uid()
        ) end,
        'category', m.category,
        'request_status', m.membership_status,
        'last_message', case
          when m.membership_status = 'accepted' or c.conversation_type = 'direct'
          then coalesce((
            select x.body from public.chat_messages x
            where x.conversation_id = c.id
              and ((c.conversation_type = 'direct' and m.membership_status = 'accepted')
                or x.created_at >= m.joined_at)
            order by x.created_at desc, x.id desc limit 1
          ), '')
          else ''
        end,
        'updated_at', c.updated_at
      ) as row_data,
      c.updated_at
    from public.chat_conversation_members m
    join public.chat_conversations c on c.id = m.conversation_id
    left join lateral (
      select pm.user_id as peer_user_id,
        coalesce(nullif(u.raw_user_meta_data->>'full_name', ''),
                 nullif(u.raw_user_meta_data->>'name', ''),
                 split_part(u.email, '@', 1)) as display_name
      from public.chat_conversation_members pm
      join auth.users u on u.id = pm.user_id
      where c.conversation_type = 'direct'
        and pm.conversation_id = c.id
        and pm.user_id <> auth.uid()
      order by pm.joined_at
      limit 1
    ) peer on true
    left join public.chat_contact_names contact_name
      on contact_name.owner_id = auth.uid()
     and contact_name.contact_id = peer.peer_user_id
    where m.user_id = auth.uid()
      and (
        m.membership_status <> 'declined'
        or (c.conversation_type = 'direct' and m.decline_reason = 'blocked')
      )
  ) q;
$$;

-- CREATE OR REPLACE preserves the existing authenticated-only function ACL.

-- Chat management actions and per-account clear/delete semantics.
-- Clear Chat and Delete Contact affect only the current user's chat view.
-- Delete Group is owner-only and removes the group for all participants.

create table if not exists public.chat_hidden_conversations (
  user_id uuid not null references auth.users(id) on delete cascade,
  conversation_id uuid not null references public.chat_conversations(id) on delete cascade,
  hidden_at timestamptz not null default now(),
  primary key (user_id, conversation_id)
);

create table if not exists public.chat_cleared_conversations (
  user_id uuid not null references auth.users(id) on delete cascade,
  conversation_id uuid not null references public.chat_conversations(id) on delete cascade,
  cleared_at timestamptz not null default now(),
  primary key (user_id, conversation_id)
);

alter table public.chat_hidden_conversations enable row level security;
alter table public.chat_cleared_conversations enable row level security;
revoke all on public.chat_hidden_conversations, public.chat_cleared_conversations
  from public, anon, authenticated;

create or replace function public.chat_clear_conversation(p_conversation_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_status text;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  select membership_status into v_status
  from public.chat_conversation_members
  where conversation_id = p_conversation_id and user_id = v_me;
  if v_status is distinct from 'accepted' then
    raise exception 'You must be an accepted chat member to clear this conversation';
  end if;

  insert into public.chat_cleared_conversations(user_id, conversation_id, cleared_at)
  values (v_me, p_conversation_id, now())
  on conflict (user_id, conversation_id) do update set cleared_at = excluded.cleared_at;
  return true;
end;
$$;

create or replace function public.chat_delete_contact(p_conversation_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_type text;
  v_peer uuid;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  select c.conversation_type into v_type
  from public.chat_conversations c
  join public.chat_conversation_members m
    on m.conversation_id = c.id and m.user_id = v_me
  where c.id = p_conversation_id;
  if v_type is distinct from 'direct' then raise exception 'Direct contact not found'; end if;

  select user_id into v_peer
  from public.chat_conversation_members
  where conversation_id = p_conversation_id and user_id <> v_me
  limit 1;
  if v_peer is null then raise exception 'Direct contact not found'; end if;

  insert into public.chat_hidden_conversations(user_id, conversation_id, hidden_at)
  values (v_me, p_conversation_id, now())
  on conflict (user_id, conversation_id) do update set hidden_at = excluded.hidden_at;

  -- Delete Contact also clears this user's visible history; the peer's history is untouched.
  insert into public.chat_cleared_conversations(user_id, conversation_id, cleared_at)
  values (v_me, p_conversation_id, now())
  on conflict (user_id, conversation_id) do update set cleared_at = excluded.cleared_at;

  delete from public.chat_contact_names
  where owner_id = v_me and contact_id = v_peer;
  return true;
end;
$$;

create or replace function public.chat_restore_hidden_direct(p_conversation_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if not exists (
    select 1 from public.chat_conversations c
    join public.chat_conversation_members m on m.conversation_id = c.id
    where c.id = p_conversation_id and c.conversation_type = 'direct'
      and m.user_id = v_me and m.membership_status = 'accepted'
  ) then raise exception 'Direct chat not found'; end if;
  delete from public.chat_hidden_conversations
  where user_id = v_me and conversation_id = p_conversation_id;
  return true;
end;
$$;

create or replace function public.chat_rename_group(p_conversation_id uuid, p_name text)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_name text := btrim(coalesce(p_name, ''));
  v_owner uuid;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if length(v_name) not between 1 and 60 then raise exception 'Group name must be 1-60 characters'; end if;
  select created_by into v_owner
  from public.chat_conversations
  where id = p_conversation_id and conversation_type = 'group'
  for update;
  if v_owner is null then raise exception 'Group not found'; end if;
  if v_owner <> v_me then raise exception 'Only the group owner can edit the group name'; end if;
  if not exists (
    select 1 from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id = v_me and membership_status = 'accepted'
  ) then raise exception 'Accepted group membership required'; end if;
  update public.chat_conversations set title = v_name, updated_at = now()
  where id = p_conversation_id;
  return true;
end;
$$;

create or replace function public.chat_delete_group(p_conversation_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_owner uuid;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  select created_by into v_owner
  from public.chat_conversations
  where id = p_conversation_id and conversation_type = 'group'
  for update;
  if v_owner is null then raise exception 'Group not found'; end if;
  if v_owner <> v_me then raise exception 'Only the group owner can delete this group'; end if;
  delete from public.chat_conversations where id = p_conversation_id;
  return true;
end;
$$;

revoke all on function public.chat_clear_conversation(uuid),
  public.chat_delete_contact(uuid), public.chat_restore_hidden_direct(uuid),
  public.chat_rename_group(uuid,text), public.chat_delete_group(uuid)
  from public, anon, authenticated;
grant execute on function public.chat_clear_conversation(uuid),
  public.chat_delete_contact(uuid), public.chat_restore_hidden_direct(uuid),
  public.chat_rename_group(uuid,text), public.chat_delete_group(uuid)
  to authenticated;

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
revoke all on function public.chat_can_read_message(uuid,timestamptz) from public, anon, authenticated;
grant execute on function public.chat_can_read_message(uuid,timestamptz) to authenticated;

drop policy if exists chat_messages_member_select on public.chat_messages;
create policy chat_messages_member_select on public.chat_messages
for select to authenticated
using (public.chat_can_read_message(conversation_id, created_at));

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
  v_cleared_at timestamptz;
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
    select user_id into v_peer from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id <> v_me limit 1;
    if v_peer is null then raise exception 'Conversation membership is inconsistent'; end if;
    v_low := least(v_me, v_peer); v_high := greatest(v_me, v_peer);
    perform pg_advisory_xact_lock(hashtextextended(v_low::text || ':' || v_high::text, 0));
  end if;

  select membership_status into v_status
  from public.chat_conversation_members
  where conversation_id = p_conversation_id and user_id = v_me for update;
  select cleared_at into v_cleared_at
  from public.chat_cleared_conversations
  where user_id = v_me and conversation_id = p_conversation_id;

  if v_status = 'accepted' then
    update public.chat_conversation_members set last_read_at = now()
    where conversation_id = p_conversation_id and user_id = v_me;
    select coalesce(jsonb_agg(jsonb_build_object(
      'id', recent.id, 'sender_id', recent.sender_id,
      'body', recent.body, 'created_at', recent.created_at
    ) order by recent.created_at, recent.id), '[]'::jsonb)
    into v_result
    from (
      select * from public.chat_messages
      where conversation_id = p_conversation_id
        and (v_type <> 'group' or created_at >= coalesce(v_joined_at, '-infinity'::timestamptz))
        and created_at > coalesce(v_cleared_at, '-infinity'::timestamptz)
      order by created_at desc, id desc limit 500
    ) recent;
    return v_result;
  elsif v_status = 'pending' and v_type = 'direct' then
    select coalesce(jsonb_agg(jsonb_build_object(
      'id', first_message.id, 'sender_id', first_message.sender_id,
      'body', first_message.body, 'created_at', first_message.created_at
    )), '[]'::jsonb)
    into v_result
    from (
      select id, sender_id, body, created_at from public.chat_messages
      where conversation_id = p_conversation_id and sender_id <> v_me
        and created_at >= greatest(coalesce(v_joined_at, '-infinity'::timestamptz), coalesce(v_cleared_at, '-infinity'::timestamptz))
      order by created_at, id limit 1
    ) first_message;
    return v_result;
  end if;
  raise exception 'Accept the group invitation before viewing messages';
end;
$$;

create or replace function public.chat_get_inbox()
returns jsonb
language sql
security definer
set search_path = pg_catalog, auth, public
as $$
  select coalesce(jsonb_agg(q.row_data order by q.updated_at desc), '[]'::jsonb)
  from (
    select jsonb_build_object(
      'id', c.id,
      'type', c.conversation_type,
      'title', case when c.conversation_type = 'group' then c.title
        else coalesce(contact_name.display_name, peer.display_name, 'Unknown user') end,
      'peer_user_id', peer.peer_user_id,
      'is_blocked_by_me', case when peer.peer_user_id is null then false else exists (
        select 1 from public.chat_user_blocks b where b.blocker_id = auth.uid() and b.blocked_id = peer.peer_user_id
      ) end,
      'is_blocked_by_peer', case when peer.peer_user_id is null then false else exists (
        select 1 from public.chat_user_blocks b where b.blocker_id = peer.peer_user_id and b.blocked_id = auth.uid()
      ) end,
      'category', m.category,
      'request_status', m.membership_status,
      'last_message', case
        when m.membership_status = 'accepted' or c.conversation_type = 'direct'
        then coalesce((
          select x.body from public.chat_messages x
          where x.conversation_id = c.id
            and ((c.conversation_type = 'direct' and m.membership_status = 'accepted') or x.created_at >= m.joined_at)
            and x.created_at > coalesce((
              select cc.cleared_at from public.chat_cleared_conversations cc
              where cc.user_id = auth.uid() and cc.conversation_id = c.id
            ), '-infinity'::timestamptz)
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
        coalesce(nullif(u.raw_user_meta_data->>'full_name',''), nullif(u.raw_user_meta_data->>'name',''), split_part(u.email,'@',1)) as display_name
      from public.chat_conversation_members pm
      join auth.users u on u.id = pm.user_id
      where c.conversation_type = 'direct' and pm.conversation_id = c.id and pm.user_id <> auth.uid()
      order by pm.joined_at limit 1
    ) peer on true
    left join public.chat_contact_names contact_name
      on contact_name.owner_id = auth.uid() and contact_name.contact_id = peer.peer_user_id
    where m.user_id = auth.uid()
      and not exists (
        select 1 from public.chat_hidden_conversations hidden
        where hidden.user_id = auth.uid() and hidden.conversation_id = c.id
      )
      and (
        m.membership_status <> 'declined'
        or (c.conversation_type = 'direct' and m.decline_reason = 'blocked')
      )
  ) q;
$$;

-- Keep existing authenticated grants on chat_get_messages/chat_get_inbox.

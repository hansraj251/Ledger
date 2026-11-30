-- Align Ledger Chat foundation (hardened pre-deployment version).
-- This migration is intended to be applied once, after the existing Ledger Online migrations.
-- Chat remains separate from Online Groups.

create table if not exists public.chat_conversations (
    id uuid primary key default gen_random_uuid(),
    conversation_type text not null check (conversation_type in ('direct','group')),
    title text,
    created_by uuid not null references auth.users(id) on delete cascade,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint chat_group_title_check check (
      (conversation_type = 'direct' and title is null)
      or (conversation_type = 'group' and length(btrim(coalesce(title,''))) between 1 and 60)
    )
);

create table if not exists public.chat_conversation_members (
    conversation_id uuid not null references public.chat_conversations(id) on delete cascade,
    user_id uuid not null references auth.users(id) on delete cascade,
    membership_status text not null default 'accepted'
      check (membership_status in ('accepted','pending','declined')),
    category text not null default 'personal'
      check (category in ('personal','work','group')),
    joined_at timestamptz not null default now(),
    last_read_at timestamptz,
    primary key (conversation_id,user_id)
);

create table if not exists public.chat_direct_pairs (
    user_low uuid not null references auth.users(id) on delete cascade,
    user_high uuid not null references auth.users(id) on delete cascade,
    conversation_id uuid not null unique references public.chat_conversations(id) on delete cascade,
    primary key (user_low,user_high),
    check (user_low < user_high)
);

create table if not exists public.chat_messages (
    id uuid primary key default gen_random_uuid(),
    conversation_id uuid not null references public.chat_conversations(id) on delete cascade,
    sender_id uuid not null references auth.users(id) on delete cascade,
    body text not null check (length(btrim(body)) between 1 and 4000),
    created_at timestamptz not null default now()
);

-- Private per-account throttle state. No client role can read or write this table.
create table if not exists public.chat_search_rate_limits (
    requester_id uuid primary key references auth.users(id) on delete cascade,
    window_started_at timestamptz not null default now(),
    window_count integer not null default 0,
    day_started_on date not null default current_date,
    daily_count integer not null default 0
);

create index if not exists chat_messages_conversation_created_idx
  on public.chat_messages(conversation_id,created_at desc);
create index if not exists chat_members_user_status_idx
  on public.chat_conversation_members(user_id,membership_status);

alter table public.chat_conversations enable row level security;
alter table public.chat_conversation_members enable row level security;
alter table public.chat_direct_pairs enable row level security;
alter table public.chat_messages enable row level security;
alter table public.chat_search_rate_limits enable row level security;

-- Clients may read only conversations and messages for which they are members.
drop policy if exists chat_conversations_member_select on public.chat_conversations;
create policy chat_conversations_member_select on public.chat_conversations
for select to authenticated using (
  exists (select 1 from public.chat_conversation_members m
          where m.conversation_id = id
            and m.user_id = auth.uid()
            and m.membership_status <> 'declined')
);

drop policy if exists chat_members_self_or_peer_select on public.chat_conversation_members;
create policy chat_members_self_or_peer_select on public.chat_conversation_members
for select to authenticated using (user_id = auth.uid());

drop policy if exists chat_messages_member_select on public.chat_messages;
create policy chat_messages_member_select on public.chat_messages
for select to authenticated using (
  exists (select 1 from public.chat_conversation_members m
          where m.conversation_id = chat_messages.conversation_id
            and m.user_id = auth.uid() and m.membership_status = 'accepted')
);

revoke all on public.chat_conversations, public.chat_conversation_members,
  public.chat_direct_pairs, public.chat_messages, public.chat_search_rate_limits
  from public, anon, authenticated;
grant select on public.chat_conversations, public.chat_conversation_members,
  public.chat_messages to authenticated;

create or replace function public.chat_search_users(p_email text)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_email text := lower(btrim(coalesce(p_email,'')));
  v_window_count integer;
  v_daily_count integer;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if length(v_email) < 5 or length(v_email) > 254
     or v_email !~ '^[^@[:space:]]+@[^@[:space:]]+\.[^@[:space:]]+$' then
    raise exception 'Enter a valid email address';
  end if;

  -- Atomic UPSERT serializes concurrent searches for this account.
  insert into public.chat_search_rate_limits as lim
    (requester_id,window_started_at,window_count,day_started_on,daily_count)
  values (v_me,now(),1,current_date,1)
  on conflict (requester_id) do update set
    window_started_at = case
      when now() >= lim.window_started_at + interval '10 minutes' then now()
      else lim.window_started_at end,
    window_count = case
      when now() >= lim.window_started_at + interval '10 minutes' then 1
      else lim.window_count + 1 end,
    day_started_on = case when current_date > lim.day_started_on then current_date else lim.day_started_on end,
    daily_count = case when current_date > lim.day_started_on then 1 else lim.daily_count + 1 end
  returning window_count,daily_count into v_window_count,v_daily_count;

  if v_window_count > 10 or v_daily_count > 50 then
    raise exception 'Search limit reached. Try again later.' using errcode = 'P0001';
  end if;

  -- Exact email match only; response is deliberately limited to fields used by the UI.
  return coalesce((
    select jsonb_agg(jsonb_build_object(
      'user_id',u.id,
      'email',lower(u.email),
      'display_name',coalesce(nullif(u.raw_user_meta_data->>'full_name',''),
                              nullif(u.raw_user_meta_data->>'name',''),
                              split_part(u.email,'@',1))
    ))
    from auth.users u
    where lower(u.email) = v_email and u.id <> v_me
  ),'[]'::jsonb);
end;
$$;

create or replace function public.chat_open_direct(p_user_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_low uuid;
  v_high uuid;
  v_conversation uuid;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if p_user_id is null or p_user_id = v_me
     or not exists(select 1 from auth.users where id = p_user_id) then
    raise exception 'User not found';
  end if;

  v_low := least(v_me,p_user_id);
  v_high := greatest(v_me,p_user_id);
  -- Prevent two simultaneous first-contact requests creating orphan conversations.
  perform pg_advisory_xact_lock(hashtextextended(v_low::text || ':' || v_high::text,0));

  select conversation_id into v_conversation
  from public.chat_direct_pairs
  where user_low = v_low and user_high = v_high;

  if v_conversation is null then
    insert into public.chat_conversations(conversation_type,created_by)
      values('direct',v_me) returning id into v_conversation;
    insert into public.chat_direct_pairs(user_low,user_high,conversation_id)
      values(v_low,v_high,v_conversation);
    insert into public.chat_conversation_members(conversation_id,user_id,membership_status,category)
      values (v_conversation,v_me,'accepted','personal'),
             (v_conversation,p_user_id,'pending','personal');
  end if;
  return jsonb_build_object('conversation_id',v_conversation);
end;
$$;

create or replace function public.chat_create_group(p_name text,p_member_ids uuid[] default '{}')
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_id uuid;
  v_member uuid;
  v_count integer;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if length(btrim(coalesce(p_name,''))) not between 1 and 60 then
    raise exception 'Group name must be 1-60 characters';
  end if;
  if coalesce(cardinality(p_member_ids),0) > 50 then
    raise exception 'A group can invite at most 50 members at a time';
  end if;
  if array_position(p_member_ids,null::uuid) is not null then
    raise exception 'Invalid group member';
  end if;
  if v_me = any(coalesce(p_member_ids,'{}'::uuid[])) then
    raise exception 'Group creator must not be listed as an invitee';
  end if;
  select count(distinct x) into v_count from unnest(coalesce(p_member_ids,'{}'::uuid[])) x;
  if v_count <> coalesce(cardinality(p_member_ids),0) then
    raise exception 'Duplicate group member';
  end if;
  if exists (
    select 1 from unnest(coalesce(p_member_ids,'{}'::uuid[])) x
    where not exists(select 1 from auth.users u where u.id = x)
  ) then raise exception 'One or more group members were not found'; end if;

  insert into public.chat_conversations(conversation_type,title,created_by)
    values('group',btrim(p_name),v_me) returning id into v_id;
  insert into public.chat_conversation_members(conversation_id,user_id,membership_status,category)
    values(v_id,v_me,'accepted','group');

  -- Invitees are pending; no one is silently enrolled or granted group history.
  foreach v_member in array coalesce(p_member_ids,'{}'::uuid[]) loop
    insert into public.chat_conversation_members(conversation_id,user_id,membership_status,category)
      values(v_id,v_member,'pending','group');
  end loop;
  return jsonb_build_object('conversation_id',v_id);
end;
$$;

create or replace function public.chat_get_inbox()
returns jsonb
language sql
security definer
set search_path = pg_catalog, auth, public
as $$
  select coalesce(jsonb_agg(q.row_data order by q.updated_at desc),'[]'::jsonb)
  from (
    select
      jsonb_build_object(
        'id',c.id,
        'type',c.conversation_type,
        'title',case when c.conversation_type = 'group' then c.title
          else coalesce(peer.display_name,'Unknown user') end,
        'category',m.category,
        'request_status',m.membership_status,
        'last_message',case
          -- Pending direct requests may preview their first message.
          -- Pending group invitees must not receive any group message preview.
          when m.membership_status = 'accepted'
               or c.conversation_type = 'direct'
          then coalesce((
            select x.body from public.chat_messages x
            where x.conversation_id = c.id
            order by x.created_at desc,x.id desc limit 1
          ),'')
          else ''
        end,
        'updated_at',c.updated_at
      ) as row_data,
      c.updated_at
    from public.chat_conversation_members m
    join public.chat_conversations c on c.id = m.conversation_id
    left join lateral (
      select coalesce(nullif(u.raw_user_meta_data->>'full_name',''),
                      nullif(u.raw_user_meta_data->>'name',''),
                      split_part(u.email,'@',1)) as display_name
      from public.chat_conversation_members pm
      join auth.users u on u.id = pm.user_id
      where c.conversation_type = 'direct'
        and pm.conversation_id = c.id
        and pm.user_id <> auth.uid()
      order by pm.joined_at
      limit 1
    ) peer on true
    where m.user_id = auth.uid()
      and m.membership_status <> 'declined'
  ) q;
$$;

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
  v_result jsonb;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  select m.membership_status,c.conversation_type
    into v_status,v_type
  from public.chat_conversation_members m
  join public.chat_conversations c on c.id = m.conversation_id
  where m.conversation_id = p_conversation_id and m.user_id = v_me;

  if v_status is null then raise exception 'Conversation access denied'; end if;

  if v_status = 'accepted' then
    update public.chat_conversation_members set last_read_at = now()
      where conversation_id = p_conversation_id and user_id = v_me;
    select coalesce(jsonb_agg(jsonb_build_object(
      'id',recent.id,'sender_id',recent.sender_id,'body',recent.body,'created_at',recent.created_at
    ) order by recent.created_at,recent.id),'[]'::jsonb)
      into v_result
    from (
      select * from public.chat_messages
      where conversation_id = p_conversation_id
      order by created_at desc,id desc limit 500
    ) recent;
    return v_result;
  elsif v_status = 'pending' and v_type = 'direct' then
    -- Unknown tab can preview only the first incoming message, never the thread history.
    select coalesce(jsonb_agg(jsonb_build_object(
      'id',first_message.id,'sender_id',first_message.sender_id,
      'body',first_message.body,'created_at',first_message.created_at
    )),'[]'::jsonb)
      into v_result
    from (
      select id,sender_id,body,created_at
      from public.chat_messages
      where conversation_id = p_conversation_id and sender_id <> v_me
      order by created_at,id limit 1
    ) first_message;
    return v_result;
  end if;

  raise exception 'Accept the group invitation before viewing messages';
end;
$$;

create or replace function public.chat_send_message(p_conversation_id uuid,p_body text)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_status text;
  v_type text;
  v_pending_peer boolean;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if length(btrim(coalesce(p_body,''))) not between 1 and 4000 then
    raise exception 'Message must be 1-4000 characters';
  end if;

  select m.membership_status,c.conversation_type
    into v_status,v_type
  from public.chat_conversation_members m
  join public.chat_conversations c on c.id = m.conversation_id
  where m.conversation_id = p_conversation_id and m.user_id = v_me
  for update of m;
  if v_status is distinct from 'accepted' then
    raise exception 'Accept the chat request before sending messages';
  end if;

  if v_type = 'direct' then
    select exists(
      select 1 from public.chat_conversation_members peer
      where peer.conversation_id = p_conversation_id
        and peer.user_id <> v_me and peer.membership_status = 'pending'
    ) into v_pending_peer;
    if v_pending_peer and exists(
      select 1 from public.chat_messages where conversation_id = p_conversation_id
    ) then
      raise exception 'The recipient has not accepted your message request yet';
    end if;
  end if;

  insert into public.chat_messages(conversation_id,sender_id,body)
    values(p_conversation_id,v_me,btrim(p_body));
  update public.chat_conversations set updated_at = now() where id = p_conversation_id;
  return jsonb_build_object('sent',true);
end;
$$;

create or replace function public.chat_accept_request(p_conversation_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  update public.chat_conversation_members set membership_status = 'accepted',joined_at = now()
    where conversation_id = p_conversation_id and user_id = auth.uid()
      and membership_status = 'pending';
  if not found then raise exception 'No pending request found'; end if;
  return true;
end;
$$;

create or replace function public.chat_set_category(p_conversation_id uuid,p_category text)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  if p_category not in ('personal','work') then raise exception 'Invalid category'; end if;
  update public.chat_conversation_members set category = p_category
    where conversation_id = p_conversation_id and user_id = auth.uid()
      and membership_status = 'accepted' and exists (
        select 1 from public.chat_conversations c
        where c.id = p_conversation_id and c.conversation_type = 'direct'
      );
  if not found then raise exception 'Conversation not found'; end if;
  return true;
end;
$$;

-- SECURITY DEFINER functions are executable only by authenticated users.
revoke all on function public.chat_search_users(text),
 public.chat_open_direct(uuid), public.chat_create_group(text,uuid[]),
 public.chat_get_inbox(), public.chat_get_messages(uuid),
 public.chat_send_message(uuid,text), public.chat_accept_request(uuid),
 public.chat_set_category(uuid,text) from public, anon, authenticated;
grant execute on function public.chat_search_users(text),
 public.chat_open_direct(uuid), public.chat_create_group(text,uuid[]),
 public.chat_get_inbox(), public.chat_get_messages(uuid),
 public.chat_send_message(uuid,text), public.chat_accept_request(uuid),
 public.chat_set_category(uuid,text) to authenticated;

-- Do not grant client access to rate-limit state or direct-pair internals.
revoke all on public.chat_direct_pairs,public.chat_search_rate_limits from public,anon,authenticated;



-- ---------------------------------------------------------------------------
-- Chat lifecycle and abuse-protection hardening.
-- Appended to the unexecuted chat foundation migration; do not run separately.
-- ---------------------------------------------------------------------------

create table if not exists public.chat_user_blocks (
    blocker_id uuid not null references auth.users(id) on delete cascade,
    blocked_id uuid not null references auth.users(id) on delete cascade,
    created_at timestamptz not null default now(),
    primary key (blocker_id, blocked_id),
    constraint chat_user_blocks_no_self check (blocker_id <> blocked_id)
);

create table if not exists public.chat_action_rate_limits (
    user_id uuid not null references auth.users(id) on delete cascade,
    action_key text not null check (action_key in ('direct_request','group_create')),
    window_started_at timestamptz not null default now(),
    window_count integer not null default 0,
    primary key (user_id, action_key)
);

alter table public.chat_user_blocks enable row level security;
alter table public.chat_action_rate_limits enable row level security;

revoke all on public.chat_user_blocks, public.chat_action_rate_limits
  from public, anon, authenticated;

-- Internal rate limiter. Only SECURITY DEFINER RPCs call this helper.
create or replace function public.chat_consume_action_limit(
    p_action text, p_limit integer, p_window_seconds integer
)
returns void
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_count integer;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if p_action not in ('direct_request','group_create')
     or p_limit < 1 or p_window_seconds < 1 then
    raise exception 'Invalid rate limit configuration';
  end if;

  insert into public.chat_action_rate_limits as lim
    (user_id,action_key,window_started_at,window_count)
  values (v_me,p_action,now(),1)
  on conflict (user_id,action_key) do update set
    window_started_at = case
      when now() >= lim.window_started_at + make_interval(secs => p_window_seconds)
      then now() else lim.window_started_at end,
    window_count = case
      when now() >= lim.window_started_at + make_interval(secs => p_window_seconds)
      then 1 else lim.window_count + 1 end
  returning window_count into v_count;

  if v_count > p_limit then
    raise exception 'Action limit reached. Try again later.';
  end if;
end;
$$;

revoke all on function public.chat_consume_action_limit(text,integer,integer)
  from public, anon, authenticated;

-- Reopening a declined request is allowed only when the user who declined it
-- initiates a fresh request. This respects the other party's prior refusal.
create or replace function public.chat_open_direct(p_user_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_low uuid;
  v_high uuid;
  v_conversation uuid;
  v_my_status text;
  v_peer_status text;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if p_user_id is null or p_user_id = v_me
     or not exists(select 1 from auth.users where id = p_user_id) then
    raise exception 'User not found';
  end if;

  if exists (
    select 1 from public.chat_user_blocks b
    where (b.blocker_id = v_me and b.blocked_id = p_user_id)
       or (b.blocker_id = p_user_id and b.blocked_id = v_me)
  ) then
    raise exception 'This user is unavailable for chat';
  end if;

  v_low := least(v_me,p_user_id);
  v_high := greatest(v_me,p_user_id);
  perform pg_advisory_xact_lock(hashtextextended(v_low::text || ':' || v_high::text,0));

  select conversation_id into v_conversation
  from public.chat_direct_pairs
  where user_low = v_low and user_high = v_high;

  if v_conversation is null then
    perform public.chat_consume_action_limit('direct_request',20,600);
    insert into public.chat_conversations(conversation_type,created_by)
      values('direct',v_me) returning id into v_conversation;
    insert into public.chat_direct_pairs(user_low,user_high,conversation_id)
      values(v_low,v_high,v_conversation);
    insert into public.chat_conversation_members(conversation_id,user_id,membership_status,category)
      values (v_conversation,v_me,'accepted','personal'),
             (v_conversation,p_user_id,'pending','personal');
  else
    select membership_status into v_my_status
    from public.chat_conversation_members
    where conversation_id = v_conversation and user_id = v_me
    for update;

    select membership_status into v_peer_status
    from public.chat_conversation_members
    where conversation_id = v_conversation and user_id = p_user_id
    for update;

    if v_my_status is null or v_peer_status is null then
      raise exception 'Conversation membership is inconsistent';
    elsif v_my_status = 'declined' then
      perform public.chat_consume_action_limit('direct_request',20,600);
      update public.chat_conversation_members
        set membership_status = 'accepted', joined_at = now(), last_read_at = null
        where conversation_id = v_conversation and user_id = v_me;
      update public.chat_conversation_members
        set membership_status = 'pending', joined_at = now(), last_read_at = null
        where conversation_id = v_conversation and user_id = p_user_id;
      update public.chat_conversations set updated_at = now()
        where id = v_conversation;
    elsif v_peer_status = 'declined' then
      raise exception 'The other user declined the previous request';
    end if;
  end if;

  return jsonb_build_object('conversation_id',v_conversation);
end;
$$;

-- Block status is enforced on both inbox visibility and message RPCs.
create or replace function public.chat_get_inbox()
returns jsonb
language sql
security definer
set search_path = pg_catalog, auth, public
as $$
  select coalesce(jsonb_agg(q.row_data order by q.updated_at desc),'[]'::jsonb)
  from (
    select
      jsonb_build_object(
        'id',c.id,
        'type',c.conversation_type,
        'title',case when c.conversation_type = 'group' then c.title
          else coalesce(peer.display_name,'Unknown user') end,
        'category',m.category,
        'request_status',m.membership_status,
        'last_message',case
          when m.membership_status = 'accepted'
               or c.conversation_type = 'direct'
          then coalesce((
            select x.body from public.chat_messages x
            where x.conversation_id = c.id
              and (m.membership_status = 'accepted' or x.created_at >= m.joined_at)
            order by x.created_at desc,x.id desc limit 1
          ),'')
          else ''
        end,
        'updated_at',c.updated_at
      ) as row_data,
      c.updated_at
    from public.chat_conversation_members m
    join public.chat_conversations c on c.id = m.conversation_id
    left join lateral (
      select coalesce(nullif(u.raw_user_meta_data->>'full_name',''),
                      nullif(u.raw_user_meta_data->>'name',''),
                      split_part(u.email,'@',1)) as display_name
      from public.chat_conversation_members pm
      join auth.users u on u.id = pm.user_id
      where c.conversation_type = 'direct'
        and pm.conversation_id = c.id
        and pm.user_id <> auth.uid()
      order by pm.joined_at
      limit 1
    ) peer on true
    where m.user_id = auth.uid()
      and m.membership_status <> 'declined'
      and (
        c.conversation_type = 'group'
        or not exists (
          select 1 from public.chat_conversation_members pm
          join public.chat_user_blocks b
            on (b.blocker_id = auth.uid() and b.blocked_id = pm.user_id)
            or (b.blocker_id = pm.user_id and b.blocked_id = auth.uid())
          where pm.conversation_id = c.id and pm.user_id <> auth.uid()
        )
      )
  ) q;
$$;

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
  v_joined_at timestamptz;
  v_result jsonb;
begin
  if v_me is null then raise exception 'Authentication required'; end if;

  select m.membership_status,c.conversation_type,m.joined_at
    into v_status,v_type,v_joined_at
  from public.chat_conversation_members m
  join public.chat_conversations c on c.id = m.conversation_id
  where m.conversation_id = p_conversation_id and m.user_id = v_me;

  if v_status is null then raise exception 'Conversation access denied'; end if;

  if v_type = 'direct' and exists (
    select 1 from public.chat_conversation_members peer
    join public.chat_user_blocks b
      on (b.blocker_id = v_me and b.blocked_id = peer.user_id)
      or (b.blocker_id = peer.user_id and b.blocked_id = v_me)
    where peer.conversation_id = p_conversation_id and peer.user_id <> v_me
  ) then
    raise exception 'Messaging is unavailable for this conversation';
  end if;

  if v_status = 'accepted' then
    update public.chat_conversation_members set last_read_at = now()
      where conversation_id = p_conversation_id and user_id = v_me;
    select coalesce(jsonb_agg(jsonb_build_object(
      'id',recent.id,'sender_id',recent.sender_id,'body',recent.body,'created_at',recent.created_at
    ) order by recent.created_at,recent.id),'[]'::jsonb)
      into v_result
    from (
      select * from public.chat_messages
      where conversation_id = p_conversation_id
      order by created_at desc,id desc limit 500
    ) recent;
    return v_result;
  elsif v_status = 'pending' and v_type = 'direct' then
    select coalesce(jsonb_agg(jsonb_build_object(
      'id',first_message.id,'sender_id',first_message.sender_id,
      'body',first_message.body,'created_at',first_message.created_at
    )),'[]'::jsonb)
      into v_result
    from (
      select id,sender_id,body,created_at
      from public.chat_messages
      where conversation_id = p_conversation_id
        and sender_id <> v_me
        and created_at >= v_joined_at
      order by created_at,id limit 1
    ) first_message;
    return v_result;
  end if;

  raise exception 'Accept the group invitation before viewing messages';
end;
$$;

create or replace function public.chat_send_message(p_conversation_id uuid,p_body text)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_status text;
  v_type text;
  v_peer_status text;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if length(btrim(coalesce(p_body,''))) not between 1 and 4000 then
    raise exception 'Message must be 1-4000 characters';
  end if;

  select m.membership_status,c.conversation_type
    into v_status,v_type
  from public.chat_conversation_members m
  join public.chat_conversations c on c.id = m.conversation_id
  where m.conversation_id = p_conversation_id and m.user_id = v_me
  for update of m;

  if v_status is distinct from 'accepted' then
    raise exception 'Accept the chat request before sending messages';
  end if;

  if v_type = 'direct' then
    select peer.membership_status into v_peer_status
    from public.chat_conversation_members peer
    where peer.conversation_id = p_conversation_id and peer.user_id <> v_me
    for update;

    if v_peer_status is null or v_peer_status = 'declined' then
      raise exception 'The recipient is unavailable for messaging';
    end if;

    if exists (
      select 1 from public.chat_conversation_members peer
      join public.chat_user_blocks b
        on (b.blocker_id = v_me and b.blocked_id = peer.user_id)
        or (b.blocker_id = peer.user_id and b.blocked_id = v_me)
      where peer.conversation_id = p_conversation_id and peer.user_id <> v_me
    ) then
      raise exception 'Messaging is unavailable for this conversation';
    end if;

    if v_peer_status = 'pending' and exists(
      select 1 from public.chat_messages where conversation_id = p_conversation_id
    ) then
      raise exception 'The recipient has not accepted your message request yet';
    end if;
  end if;

  insert into public.chat_messages(conversation_id,sender_id,body)
    values(p_conversation_id,v_me,btrim(p_body));
  update public.chat_conversations set updated_at = now() where id = p_conversation_id;
  return jsonb_build_object('sent',true);
end;
$$;

create or replace function public.chat_create_group(p_name text,p_member_ids uuid[] default '{}')
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_id uuid;
  v_member uuid;
  v_count integer;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if length(btrim(coalesce(p_name,''))) not between 1 and 60 then
    raise exception 'Group name must be 1-60 characters';
  end if;
  if coalesce(cardinality(p_member_ids),0) > 50 then
    raise exception 'A group can invite at most 50 members at a time';
  end if;
  if array_position(p_member_ids,null::uuid) is not null then
    raise exception 'Invalid group member';
  end if;
  if v_me = any(coalesce(p_member_ids,'{}'::uuid[])) then
    raise exception 'Group creator must not be listed as an invitee';
  end if;
  select count(distinct x) into v_count from unnest(coalesce(p_member_ids,'{}'::uuid[])) x;
  if v_count <> coalesce(cardinality(p_member_ids),0) then
    raise exception 'Duplicate group member';
  end if;
  if exists (
    select 1 from unnest(coalesce(p_member_ids,'{}'::uuid[])) x
    where not exists(select 1 from auth.users u where u.id = x)
  ) then raise exception 'One or more group members were not found'; end if;

  perform public.chat_consume_action_limit('group_create',10,3600);

  insert into public.chat_conversations(conversation_type,title,created_by)
    values('group',btrim(p_name),v_me) returning id into v_id;
  insert into public.chat_conversation_members(conversation_id,user_id,membership_status,category)
    values(v_id,v_me,'accepted','group');

  foreach v_member in array coalesce(p_member_ids,'{}'::uuid[]) loop
    insert into public.chat_conversation_members(conversation_id,user_id,membership_status,category)
      values(v_id,v_member,'pending','group');
  end loop;
  return jsonb_build_object('conversation_id',v_id);
end;
$$;

create or replace function public.chat_decline_request(p_conversation_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  update public.chat_conversation_members
    set membership_status = 'declined', last_read_at = null
  where conversation_id = p_conversation_id
    and user_id = auth.uid()
    and membership_status = 'pending';
  if not found then raise exception 'No pending invitation or request found'; end if;
  return true;
end;
$$;

create or replace function public.chat_block_user(p_user_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if p_user_id is null or p_user_id = v_me
     or not exists(select 1 from auth.users where id = p_user_id) then
    raise exception 'User not found';
  end if;

  insert into public.chat_user_blocks(blocker_id,blocked_id)
    values(v_me,p_user_id)
    on conflict (blocker_id,blocked_id) do nothing;

  -- A pending direct request from the blocked account is declined.
  update public.chat_conversation_members target
    set membership_status = 'declined', last_read_at = null
  from public.chat_conversation_members mine
  join public.chat_conversations c on c.id = mine.conversation_id
  where c.conversation_type = 'direct'
    and mine.conversation_id = target.conversation_id
    and mine.user_id = v_me
    and target.user_id = p_user_id
    and target.membership_status = 'pending';

  return true;
end;
$$;

create or replace function public.chat_unblock_user(p_user_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  delete from public.chat_user_blocks
    where blocker_id = auth.uid() and blocked_id = p_user_id;
  return true;
end;
$$;

-- Group creator can remove another member; a member can leave voluntarily.
create or replace function public.chat_remove_group_member(
    p_conversation_id uuid, p_user_id uuid
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_creator uuid;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  select created_by into v_creator from public.chat_conversations
    where id = p_conversation_id and conversation_type = 'group';
  if v_creator is null then raise exception 'Group not found'; end if;
  if v_creator <> v_me then raise exception 'Only the group creator can remove members'; end if;
  if p_user_id = v_me then raise exception 'Creator cannot remove themselves; use group ownership transfer first'; end if;

  delete from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id = p_user_id;
  if not found then raise exception 'Group member not found'; end if;
  return true;
end;
$$;

create or replace function public.chat_leave_group(p_conversation_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_creator uuid;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  select created_by into v_creator from public.chat_conversations
    where id = p_conversation_id and conversation_type = 'group';
  if v_creator is null then raise exception 'Group not found'; end if;
  if v_creator = v_me then raise exception 'Group creator cannot leave without transferring ownership'; end if;

  delete from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id = v_me;
  if not found then raise exception 'Group membership not found'; end if;
  return true;
end;
$$;

revoke all on function public.chat_decline_request(uuid),
  public.chat_block_user(uuid), public.chat_unblock_user(uuid),
  public.chat_remove_group_member(uuid,uuid), public.chat_leave_group(uuid)
  from public, anon, authenticated;

grant execute on function public.chat_decline_request(uuid),
  public.chat_block_user(uuid), public.chat_unblock_user(uuid),
  public.chat_remove_group_member(uuid,uuid), public.chat_leave_group(uuid)
  to authenticated;

-- Reassert grants after replacing existing RPC definitions.
revoke all on function public.chat_open_direct(uuid),
  public.chat_create_group(text,uuid[]), public.chat_get_inbox(),
  public.chat_get_messages(uuid), public.chat_send_message(uuid,text)
  from public, anon, authenticated;

grant execute on function public.chat_open_direct(uuid),
  public.chat_create_group(text,uuid[]), public.chat_get_inbox(),
  public.chat_get_messages(uuid), public.chat_send_message(uuid,text)
  to authenticated;

-- Chat final SQL audit correction: blocked-user search and block list.

-- Do not expose a user in exact-email search if either account has blocked the other.
create or replace function public.chat_search_users(p_email text)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_email text := lower(btrim(coalesce(p_email,'')));
  v_window_count integer;
  v_daily_count integer;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if length(v_email) < 5 or length(v_email) > 254
     or v_email !~ '^[^@[:space:]]+@[^@[:space:]]+\.[^@[:space:]]+$' then
    raise exception 'Enter a valid email address';
  end if;

  insert into public.chat_search_rate_limits as lim
    (requester_id,window_started_at,window_count,day_started_on,daily_count)
  values (v_me,now(),1,current_date,1)
  on conflict (requester_id) do update set
    window_started_at = case
      when now() >= lim.window_started_at + interval '10 minutes' then now()
      else lim.window_started_at end,
    window_count = case
      when now() >= lim.window_started_at + interval '10 minutes' then 1
      else lim.window_count + 1 end,
    day_started_on = case
      when current_date > lim.day_started_on then current_date
      else lim.day_started_on end,
    daily_count = case
      when current_date > lim.day_started_on then 1
      else lim.daily_count + 1 end
  returning window_count,daily_count into v_window_count,v_daily_count;

  if v_window_count > 10 or v_daily_count > 50 then
    raise exception 'Search limit reached. Try again later.' using errcode = 'P0001';
  end if;

  return coalesce((
    select jsonb_agg(jsonb_build_object(
      'user_id',u.id,
      'email',lower(u.email),
      'display_name',coalesce(nullif(u.raw_user_meta_data->>'full_name',''),
                              nullif(u.raw_user_meta_data->>'name',''),
                              split_part(u.email,'@',1))
    ))
    from auth.users u
    where lower(u.email) = v_email
      and u.id <> v_me
      and not exists (
        select 1 from public.chat_user_blocks b
        where (b.blocker_id = v_me and b.blocked_id = u.id)
           or (b.blocker_id = u.id and b.blocked_id = v_me)
      )
  ),'[]'::jsonb);
end;
$$;

create or replace function public.chat_get_blocked_users()
returns jsonb
language sql
security definer
set search_path = pg_catalog, auth, public
as $$
  select coalesce(jsonb_agg(jsonb_build_object(
    'user_id',u.id,
    'email',lower(u.email),
    'display_name',coalesce(nullif(u.raw_user_meta_data->>'full_name',''),
                            nullif(u.raw_user_meta_data->>'name',''),
                            split_part(u.email,'@',1)),
    'blocked_at',b.created_at
  ) order by b.created_at desc),'[]'::jsonb)
  from public.chat_user_blocks b
  join auth.users u on u.id = b.blocked_id
  where b.blocker_id = auth.uid();
$$;

revoke all on function public.chat_search_users(text),
  public.chat_get_blocked_users()
  from public, anon, authenticated;

grant execute on function public.chat_search_users(text),
  public.chat_get_blocked_users()
  to authenticated;



-- ---------------------------------------------------------------------------
-- Chat block/decline lifecycle and pair-level serialization correction.
-- Appended to the unexecuted foundation migration; do not run separately.
-- ---------------------------------------------------------------------------

alter table public.chat_conversation_members
  add column if not exists decline_reason text
    check (decline_reason in ('user_declined','blocked')),
  add column if not exists declined_by uuid references auth.users(id) on delete set null;

-- Keep the decline metadata internally consistent.
alter table public.chat_conversation_members
  drop constraint if exists chat_members_decline_metadata_check;
alter table public.chat_conversation_members
  add constraint chat_members_decline_metadata_check
  check (
    (membership_status <> 'declined' and decline_reason is null and declined_by is null)
    or
    (membership_status = 'declined' and (
      (decline_reason = 'user_declined' and declined_by = user_id)
      or (decline_reason = 'blocked' and declined_by is null)
    ))
  );

-- A declined request can be retried only when the caller is the user who
-- previously declined, or the previous decline was system-generated by block.
create or replace function public.chat_open_direct(p_user_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_low uuid;
  v_high uuid;
  v_conversation uuid;
  v_my_status text;
  v_peer_status text;
  v_my_reason text;
  v_peer_reason text;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if p_user_id is null or p_user_id = v_me
     or not exists(select 1 from auth.users where id = p_user_id) then
    raise exception 'User not found';
  end if;

  v_low := least(v_me,p_user_id);
  v_high := greatest(v_me,p_user_id);
  perform pg_advisory_xact_lock(hashtextextended(v_low::text || ':' || v_high::text,0));

  if exists (
    select 1 from public.chat_user_blocks b
    where (b.blocker_id = v_me and b.blocked_id = p_user_id)
       or (b.blocker_id = p_user_id and b.blocked_id = v_me)
  ) then
    raise exception 'This user is unavailable for chat';
  end if;

  select conversation_id into v_conversation
  from public.chat_direct_pairs
  where user_low = v_low and user_high = v_high;

  if v_conversation is null then
    perform public.chat_consume_action_limit('direct_request',20,600);
    insert into public.chat_conversations(conversation_type,created_by)
      values('direct',v_me) returning id into v_conversation;
    insert into public.chat_direct_pairs(user_low,user_high,conversation_id)
      values(v_low,v_high,v_conversation);
    insert into public.chat_conversation_members(
      conversation_id,user_id,membership_status,category,decline_reason,declined_by
    )
    values
      (v_conversation,v_me,'accepted','personal',null,null),
      (v_conversation,p_user_id,'pending','personal',null,null);
  else
    perform 1
    from public.chat_conversation_members
    where conversation_id = v_conversation
      and user_id in (v_me,p_user_id)
    order by user_id
    for update;

    select membership_status,decline_reason
      into v_my_status,v_my_reason
    from public.chat_conversation_members
    where conversation_id = v_conversation and user_id = v_me;

    select membership_status,decline_reason
      into v_peer_status,v_peer_reason
    from public.chat_conversation_members
    where conversation_id = v_conversation and user_id = p_user_id;

    if v_my_status is null or v_peer_status is null then
      raise exception 'Conversation membership is inconsistent';
    elsif v_peer_status = 'declined'
          and v_peer_reason = 'user_declined' then
      raise exception 'The other user declined the previous request';
    elsif v_my_status = 'declined'
          and v_my_reason = 'user_declined' then
      -- The caller had declined the other user's earlier request and may
      -- now initiate a fresh request. The other user must accept it.
      perform public.chat_consume_action_limit('direct_request',20,600);
      update public.chat_conversation_members
        set membership_status = 'accepted', joined_at = now(),
            last_read_at = null, decline_reason = null, declined_by = null
        where conversation_id = v_conversation and user_id = v_me;
      update public.chat_conversation_members
        set membership_status = 'pending', joined_at = now(),
            last_read_at = null, decline_reason = null, declined_by = null
        where conversation_id = v_conversation and user_id = p_user_id;
      update public.chat_conversations set updated_at = now()
        where id = v_conversation;
    elsif v_my_status = 'declined'
          or v_peer_status = 'declined' then
      -- A block-generated decline is not treated as an explicit refusal.
      -- Only the current caller can initiate the new request after unblock.
      if coalesce(v_my_reason,'') = 'blocked'
         or coalesce(v_peer_reason,'') = 'blocked' then
        perform public.chat_consume_action_limit('direct_request',20,600);
        update public.chat_conversation_members
          set membership_status = 'accepted', joined_at = now(),
              last_read_at = null, decline_reason = null, declined_by = null
          where conversation_id = v_conversation and user_id = v_me;
        update public.chat_conversation_members
          set membership_status = 'pending', joined_at = now(),
              last_read_at = null, decline_reason = null, declined_by = null
          where conversation_id = v_conversation and user_id = p_user_id;
        update public.chat_conversations set updated_at = now()
          where id = v_conversation;
      else
        raise exception 'This request cannot be reopened';
      end if;
    end if;
  end if;

  return jsonb_build_object('conversation_id',v_conversation);
end;
$$;

-- Explicit user decline is recorded separately from a block-generated decline.
create or replace function public.chat_decline_request(p_conversation_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_type text;
  v_peer uuid;
  v_low uuid;
  v_high uuid;
begin
  if v_me is null then raise exception 'Authentication required'; end if;

  select c.conversation_type into v_type
  from public.chat_conversations c
  join public.chat_conversation_members m
    on m.conversation_id = c.id and m.user_id = v_me
  where c.id = p_conversation_id and m.membership_status = 'pending';

  if v_type is null then raise exception 'No pending invitation or request found'; end if;

  if v_type = 'direct' then
    select user_id into v_peer
    from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id <> v_me
    limit 1;
    if v_peer is null then raise exception 'Conversation membership is inconsistent'; end if;
    v_low := least(v_me,v_peer);
    v_high := greatest(v_me,v_peer);
    perform pg_advisory_xact_lock(hashtextextended(v_low::text || ':' || v_high::text,0));
  end if;

  update public.chat_conversation_members
    set membership_status = 'declined',
        last_read_at = null,
        decline_reason = 'user_declined',
        declined_by = v_me
  where conversation_id = p_conversation_id
    and user_id = v_me
    and membership_status = 'pending';

  if not found then raise exception 'No pending invitation or request found'; end if;
  return true;
end;
$$;

-- Block operation and direct-message operations share the same pair advisory lock.
create or replace function public.chat_block_user(p_user_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_low uuid;
  v_high uuid;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if p_user_id is null or p_user_id = v_me
     or not exists(select 1 from auth.users where id = p_user_id) then
    raise exception 'User not found';
  end if;

  v_low := least(v_me,p_user_id);
  v_high := greatest(v_me,p_user_id);
  perform pg_advisory_xact_lock(hashtextextended(v_low::text || ':' || v_high::text,0));

  insert into public.chat_user_blocks(blocker_id,blocked_id)
    values(v_me,p_user_id)
    on conflict (blocker_id,blocked_id) do nothing;

  -- Cancel whichever side is pending. A block must not leave the blocker's
  -- own incoming request pending when the peer is already accepted.
  update public.chat_conversation_members pending_member
    set membership_status = 'declined',
        last_read_at = null,
        decline_reason = 'blocked',
        declined_by = null
  from public.chat_conversations c
  where c.id = pending_member.conversation_id
    and c.conversation_type = 'direct'
    and pending_member.user_id in (v_me,p_user_id)
    and pending_member.membership_status = 'pending'
    and exists (
      select 1
      from public.chat_conversation_members mine
      where mine.conversation_id = c.id
        and mine.user_id in (v_me,p_user_id)
        and mine.membership_status = 'pending'
    )
    and exists (
      select 1
      from public.chat_conversation_members peer
      where peer.conversation_id = c.id
        and peer.user_id in (v_me,p_user_id)
        and peer.user_id <> pending_member.user_id
    );

  return true;
end;
$$;

create or replace function public.chat_unblock_user(p_user_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_low uuid;
  v_high uuid;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if p_user_id is null or p_user_id = v_me then
    raise exception 'Invalid user';
  end if;

  v_low := least(v_me,p_user_id);
  v_high := greatest(v_me,p_user_id);
  perform pg_advisory_xact_lock(hashtextextended(v_low::text || ':' || v_high::text,0));

  delete from public.chat_user_blocks
    where blocker_id = v_me and blocked_id = p_user_id;
  return true;
end;
$$;

-- Acceptance checks for blocks while holding the same pair lock.
create or replace function public.chat_accept_request(p_conversation_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_type text;
  v_peer uuid;
  v_low uuid;
  v_high uuid;
begin
  if v_me is null then raise exception 'Authentication required'; end if;

  select c.conversation_type into v_type
  from public.chat_conversations c
  join public.chat_conversation_members m
    on m.conversation_id = c.id and m.user_id = v_me
  where c.id = p_conversation_id and m.membership_status = 'pending';

  if v_type is null then raise exception 'No pending request found'; end if;

  if v_type = 'direct' then
    select user_id into v_peer
    from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id <> v_me
    limit 1;
    if v_peer is null then raise exception 'Conversation membership is inconsistent'; end if;

    v_low := least(v_me,v_peer);
    v_high := greatest(v_me,v_peer);
    perform pg_advisory_xact_lock(hashtextextended(v_low::text || ':' || v_high::text,0));

    if exists (
      select 1 from public.chat_user_blocks b
      where (b.blocker_id = v_me and b.blocked_id = v_peer)
         or (b.blocker_id = v_peer and b.blocked_id = v_me)
    ) then
      raise exception 'This user is unavailable for chat';
    end if;
  end if;

  update public.chat_conversation_members
    set membership_status = 'accepted',
        joined_at = now(),
        last_read_at = null,
        decline_reason = null,
        declined_by = null
  where conversation_id = p_conversation_id
    and user_id = v_me
    and membership_status = 'pending';

  if not found then raise exception 'No pending request found'; end if;
  return true;
end;
$$;

-- Direct message send serializes with block/open/accept operations and checks
-- the block table only after obtaining the pair lock.
create or replace function public.chat_send_message(p_conversation_id uuid,p_body text)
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
  v_peer_status text;
  v_low uuid;
  v_high uuid;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if length(btrim(coalesce(p_body,''))) not between 1 and 4000 then
    raise exception 'Message must be 1-4000 characters';
  end if;

  select c.conversation_type into v_type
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

    v_low := least(v_me,v_peer);
    v_high := greatest(v_me,v_peer);
    perform pg_advisory_xact_lock(hashtextextended(v_low::text || ':' || v_high::text,0));

    perform 1
    from public.chat_conversation_members
    where conversation_id = p_conversation_id
      and user_id in (v_me,v_peer)
    order by user_id
    for update;

    select membership_status into v_status
    from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id = v_me;

    select membership_status into v_peer_status
    from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id = v_peer;

    if v_status is distinct from 'accepted' then
      raise exception 'Accept the chat request before sending messages';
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
    if v_peer_status = 'pending' and exists(
      select 1 from public.chat_messages where conversation_id = p_conversation_id
    ) then
      raise exception 'The recipient has not accepted your message request yet';
    end if;
  else
    select membership_status into v_status
    from public.chat_conversation_members
    where conversation_id = p_conversation_id and user_id = v_me
    for update;
    if v_status is distinct from 'accepted' then
      raise exception 'Accept the group invitation before sending messages';
    end if;
  end if;

  insert into public.chat_messages(conversation_id,sender_id,body)
    values(p_conversation_id,v_me,btrim(p_body));
  update public.chat_conversations set updated_at = now() where id = p_conversation_id;
  return jsonb_build_object('sent',true);
end;
$$;

-- Serialize direct-message reads with block changes so a concurrent block
-- cannot race past the access check.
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

  select c.conversation_type,m.joined_at
    into v_type,v_joined_at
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

    v_low := least(v_me,v_peer);
    v_high := greatest(v_me,v_peer);
    perform pg_advisory_xact_lock(hashtextextended(v_low::text || ':' || v_high::text,0));

    if exists (
      select 1 from public.chat_user_blocks b
      where (b.blocker_id = v_me and b.blocked_id = v_peer)
         or (b.blocker_id = v_peer and b.blocked_id = v_me)
    ) then
      raise exception 'Messaging is unavailable for this conversation';
    end if;
  end if;

  select membership_status into v_status
  from public.chat_conversation_members
  where conversation_id = p_conversation_id and user_id = v_me
  for update;

  if v_status = 'accepted' then
    update public.chat_conversation_members set last_read_at = now()
      where conversation_id = p_conversation_id and user_id = v_me;
    select coalesce(jsonb_agg(jsonb_build_object(
      'id',recent.id,'sender_id',recent.sender_id,'body',recent.body,'created_at',recent.created_at
    ) order by recent.created_at,recent.id),'[]'::jsonb)
      into v_result
    from (
      select * from public.chat_messages
      where conversation_id = p_conversation_id
        and (v_type <> 'group' or created_at >= coalesce(v_joined_at, '-infinity'::timestamptz))
      order by created_at desc,id desc limit 500
    ) recent;
    return v_result;
  elsif v_status = 'pending' and v_type = 'direct' then
    select coalesce(jsonb_agg(jsonb_build_object(
      'id',first_message.id,'sender_id',first_message.sender_id,
      'body',first_message.body,'created_at',first_message.created_at
    )),'[]'::jsonb)
      into v_result
    from (
      select id,sender_id,body,created_at
      from public.chat_messages
      where conversation_id = p_conversation_id
        and sender_id <> v_me
        and created_at >= v_joined_at
      order by created_at,id limit 1
    ) first_message;
    return v_result;
  end if;

  raise exception 'Accept the group invitation before viewing messages';
end;
$$;

-- Reassert the function execution boundary after replacing RPCs.
revoke all on function public.chat_open_direct(uuid),
  public.chat_decline_request(uuid), public.chat_block_user(uuid),
  public.chat_unblock_user(uuid), public.chat_accept_request(uuid),
  public.chat_send_message(uuid,text), public.chat_get_messages(uuid)
  from public, anon, authenticated;

grant execute on function public.chat_open_direct(uuid),
  public.chat_decline_request(uuid), public.chat_block_user(uuid),
  public.chat_unblock_user(uuid), public.chat_accept_request(uuid),
  public.chat_send_message(uuid,text), public.chat_get_messages(uuid)
  to authenticated;

-- ---------------------------------------------------------------------------
-- Chat lifecycle UI support: direct peer lookup, peer read status,
-- and safe group ownership transfer. Append to the unexecuted foundation migration.
-- ---------------------------------------------------------------------------

create or replace function public.chat_get_direct_peer(p_conversation_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_peer uuid;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if not exists (
    select 1 from public.chat_conversations c
    join public.chat_conversation_members m on m.conversation_id = c.id
    where c.id = p_conversation_id and c.conversation_type = 'direct' and m.user_id = v_me
  ) then
    raise exception 'Direct conversation not found';
  end if;
  select user_id into v_peer
  from public.chat_conversation_members
  where conversation_id = p_conversation_id and user_id <> v_me
  limit 1;
  if v_peer is null then raise exception 'Conversation membership is inconsistent'; end if;
  return jsonb_build_object('user_id',v_peer);
end;
$$;

create or replace function public.chat_get_peer_read_status(p_conversation_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_peer uuid;
  v_last_read timestamptz;
  v_latest_mine_created timestamptz;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  select pm.user_id,pm.last_read_at into v_peer,v_last_read
  from public.chat_conversation_members mine
  join public.chat_conversations c on c.id = mine.conversation_id and c.conversation_type = 'direct'
  join public.chat_conversation_members pm on pm.conversation_id = mine.conversation_id and pm.user_id <> v_me
  where mine.conversation_id = p_conversation_id and mine.user_id = v_me
    and mine.membership_status = 'accepted' and pm.membership_status = 'accepted';
  if v_peer is null then raise exception 'Accepted direct conversation not found'; end if;
  if exists (
    select 1 from public.chat_user_blocks b
    where (b.blocker_id = v_me and b.blocked_id = v_peer)
       or (b.blocker_id = v_peer and b.blocked_id = v_me)
  ) then raise exception 'Messaging is unavailable for this conversation'; end if;

  select max(m.created_at) into v_latest_mine_created
  from public.chat_messages m
  where m.conversation_id = p_conversation_id and m.sender_id = v_me;

  return jsonb_build_object(
    'peer_last_read_at',v_last_read,
    'peer_has_read_latest',(
      v_last_read is not null
      and v_latest_mine_created is not null
      and v_last_read >= v_latest_mine_created
    )
  );
end;
$$;

create or replace function public.chat_transfer_group_ownership(
  p_conversation_id uuid,
  p_new_owner_id uuid
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if p_new_owner_id is null or p_new_owner_id = v_me then
    raise exception 'Select another accepted group member';
  end if;
  update public.chat_conversations c
    set created_by = p_new_owner_id, updated_at = now()
  where c.id = p_conversation_id
    and c.conversation_type = 'group'
    and c.created_by = v_me
    and exists (
      select 1 from public.chat_conversation_members m
      where m.conversation_id = c.id
        and m.user_id = p_new_owner_id
        and m.membership_status = 'accepted'
    );
  if not found then
    raise exception 'Group not found, you are not its owner, or the new owner is not an accepted member';
  end if;
  return true;
end;
$$;

revoke all on function public.chat_get_direct_peer(uuid),
  public.chat_get_peer_read_status(uuid),
  public.chat_transfer_group_ownership(uuid,uuid)
  from public, anon, authenticated;

grant execute on function public.chat_get_direct_peer(uuid),
  public.chat_get_peer_read_status(uuid),
  public.chat_transfer_group_ownership(uuid,uuid)
  to authenticated;


-- ---------------------------------------------------------------------------
-- Chat phase 2: group membership management and Realtime publication.
-- Group members are visible only to accepted members. New invitees remain pending.
-- ---------------------------------------------------------------------------

create or replace function public.chat_get_group_details(p_conversation_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_owner uuid;
  v_title text;
  v_members jsonb;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  select c.created_by,c.title into v_owner,v_title
  from public.chat_conversations c
  where c.id = p_conversation_id and c.conversation_type = 'group';
  if v_owner is null then raise exception 'Group not found'; end if;
  if not exists (
    select 1 from public.chat_conversation_members m
    where m.conversation_id = p_conversation_id
      and m.user_id = v_me and m.membership_status = 'accepted'
  ) then raise exception 'Accepted group membership required'; end if;

  select coalesce(jsonb_agg(jsonb_build_object(
    'user_id',m.user_id,
    'email',lower(u.email),
    'display_name',coalesce(nullif(u.raw_user_meta_data->>'full_name',''),
                            nullif(u.raw_user_meta_data->>'name',''),
                            split_part(u.email,'@',1)),
    'membership_status',m.membership_status,
    'is_owner',(m.user_id = v_owner)
  ) order by (m.user_id = v_owner) desc, m.joined_at, lower(u.email)), '[]'::jsonb)
  into v_members
  from public.chat_conversation_members m
  join auth.users u on u.id = m.user_id
  where m.conversation_id = p_conversation_id;

  return jsonb_build_object(
    'conversation_id',p_conversation_id,
    'title',v_title,
    'owner_id',v_owner,
    'current_user_id',v_me,
    'members',v_members
  );
end;
$$;

create or replace function public.chat_add_group_members(
  p_conversation_id uuid,
  p_member_ids uuid[]
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_member uuid;
  v_count integer;
  v_owner uuid;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if coalesce(cardinality(p_member_ids),0) < 1
     or cardinality(p_member_ids) > 50 then
    raise exception 'Select between 1 and 50 members';
  end if;
  if array_position(p_member_ids,null::uuid) is not null
     or v_me = any(p_member_ids) then
    raise exception 'Invalid group member selection';
  end if;
  select count(distinct x) into v_count from unnest(p_member_ids) x;
  if v_count <> cardinality(p_member_ids) then raise exception 'Duplicate group member'; end if;

  select c.created_by into v_owner
  from public.chat_conversations c
  where c.id = p_conversation_id and c.conversation_type = 'group'
  for update;
  if v_owner is null then raise exception 'Group not found'; end if;
  if v_owner <> v_me then raise exception 'Only the group owner can invite members'; end if;

  if exists (
    select 1 from unnest(p_member_ids) x
    where not exists(select 1 from auth.users u where u.id = x)
  ) then raise exception 'One or more selected users were not found'; end if;

  foreach v_member in array p_member_ids loop
    insert into public.chat_conversation_members as existing_member(
      conversation_id,user_id,membership_status,category,joined_at,last_read_at
    ) values (
      p_conversation_id,v_member,'pending','group',now(),null
    )
    on conflict (conversation_id,user_id) do update
      set membership_status = 'pending',
          joined_at = now(),
          last_read_at = null,
          decline_reason = null,
          declined_by = null
      where existing_member.membership_status = 'declined';

    if not found then
      raise exception 'A selected user is already a member or has a pending invitation';
    end if;
  end loop;
  update public.chat_conversations set updated_at = now() where id = p_conversation_id;
  return true;
end;
$$;

revoke all on function public.chat_get_group_details(uuid),
  public.chat_add_group_members(uuid,uuid[])
  from public, anon, authenticated;
grant execute on function public.chat_get_group_details(uuid),
  public.chat_add_group_members(uuid,uuid[])
  to authenticated;

-- Enable INSERT events for the chat message table. RLS still controls which
-- authenticated members can receive row-change payloads. This is idempotent.
do $$
begin
  if exists (select 1 from pg_publication where pubname = 'supabase_realtime')
     and not exists (
       select 1 from pg_publication_tables
       where pubname = 'supabase_realtime'
         and schemaname = 'public'
         and tablename = 'chat_messages'
     ) then
    alter publication supabase_realtime add table public.chat_messages;
  end if;
end;
$$;


-- Align Ledger Chat final pre-deployment security correction.
-- Append this patch to the existing unexecuted 20261130150000_chat_foundation.sql migration.
-- It does not alter Online Groups or Attendance objects.

-- ---------------------------------------------------------------------------
-- 1. Centralized RLS predicate for chat message reads.
--    Enforces accepted membership, group joined_at history boundary, and
--    mutual direct-chat block state even for direct PostgREST table queries.
-- ---------------------------------------------------------------------------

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
begin
  if v_me is null or p_conversation_id is null or p_message_created_at is null then
    return false;
  end if;

  select c.conversation_type, m.joined_at, m.membership_status
    into v_type, v_joined_at, v_status
  from public.chat_conversations c
  join public.chat_conversation_members m
    on m.conversation_id = c.id
   and m.user_id = v_me
  where c.id = p_conversation_id;

  if v_status is distinct from 'accepted' then
    return false;
  end if;

  if v_type = 'group' then
    return v_joined_at is not null
       and p_message_created_at >= v_joined_at;
  elsif v_type = 'direct' then
    return not exists (
      select 1
      from public.chat_conversation_members peer
      join public.chat_user_blocks b
        on (b.blocker_id = v_me and b.blocked_id = peer.user_id)
        or (b.blocker_id = peer.user_id and b.blocked_id = v_me)
      where peer.conversation_id = p_conversation_id
        and peer.user_id <> v_me
    );
  end if;

  return false;
end;
$$;

revoke all on function public.chat_can_read_message(uuid,timestamptz)
  from public, anon, authenticated;
grant execute on function public.chat_can_read_message(uuid,timestamptz)
  to authenticated;

drop policy if exists chat_messages_member_select on public.chat_messages;

create policy chat_messages_member_select
on public.chat_messages
for select
to authenticated
using (
  public.chat_can_read_message(conversation_id, created_at)
);

-- ---------------------------------------------------------------------------
-- 2. Serialize group membership mutations against ownership transfer.
--    All three operations lock the same parent conversation row first.
-- ---------------------------------------------------------------------------

create or replace function public.chat_remove_group_member(
  p_conversation_id uuid,
  p_user_id uuid
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_creator uuid;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if p_user_id is null then raise exception 'Group member not found'; end if;

  select created_by into v_creator
  from public.chat_conversations
  where id = p_conversation_id and conversation_type = 'group'
  for update;

  if v_creator is null then raise exception 'Group not found'; end if;
  if v_creator <> v_me then
    raise exception 'Only the group creator can remove members';
  end if;
  if p_user_id = v_me then
    raise exception 'Creator cannot remove themselves; use group ownership transfer first';
  end if;

  delete from public.chat_conversation_members
  where conversation_id = p_conversation_id and user_id = p_user_id;

  if not found then raise exception 'Group member not found'; end if;
  return true;
end;
$$;

create or replace function public.chat_leave_group(
  p_conversation_id uuid
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_creator uuid;
begin
  if v_me is null then raise exception 'Authentication required'; end if;

  select created_by into v_creator
  from public.chat_conversations
  where id = p_conversation_id and conversation_type = 'group'
  for update;

  if v_creator is null then raise exception 'Group not found'; end if;
  if v_creator = v_me then
    raise exception 'Group creator cannot leave without transferring ownership';
  end if;

  delete from public.chat_conversation_members
  where conversation_id = p_conversation_id and user_id = v_me;

  if not found then raise exception 'Group membership not found'; end if;
  return true;
end;
$$;

create or replace function public.chat_transfer_group_ownership(
  p_conversation_id uuid,
  p_new_owner_id uuid
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_creator uuid;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if p_new_owner_id is null or p_new_owner_id = v_me then
    raise exception 'Select another accepted group member';
  end if;

  -- Lock the same parent row used by remove/leave before validating membership.
  select created_by into v_creator
  from public.chat_conversations
  where id = p_conversation_id and conversation_type = 'group'
  for update;

  if v_creator is null then raise exception 'Group not found'; end if;
  if v_creator <> v_me then raise exception 'You are not the group owner'; end if;

  if not exists (
    select 1 from public.chat_conversation_members m
    where m.conversation_id = p_conversation_id
      and m.user_id = p_new_owner_id
      and m.membership_status = 'accepted'
  ) then
    raise exception 'The new owner must be an accepted group member';
  end if;

  update public.chat_conversations
  set created_by = p_new_owner_id, updated_at = now()
  where id = p_conversation_id;

  return true;
end;
$$;

-- Preserve the existing authenticated-only RPC execution boundary.
revoke all on function public.chat_remove_group_member(uuid,uuid),
  public.chat_leave_group(uuid),
  public.chat_transfer_group_ownership(uuid,uuid)
  from public, anon, authenticated;

grant execute on function public.chat_remove_group_member(uuid,uuid),
  public.chat_leave_group(uuid),
  public.chat_transfer_group_ownership(uuid,uuid)
  to authenticated;



-- Prevent accepted new group members from seeing pre-join text in inbox preview.
-- Replaces the active chat_get_inbox() definition without changing its RPC ACL.

create or replace function public.chat_get_inbox()
returns jsonb
language sql
security definer
set search_path = pg_catalog, auth, public
as $$
  select coalesce(jsonb_agg(q.row_data order by q.updated_at desc),'[]'::jsonb)
  from (
    select
      jsonb_build_object(
        'id',c.id,
        'type',c.conversation_type,
        'title',case when c.conversation_type = 'group' then c.title
          else coalesce(peer.display_name,'Unknown user') end,
        'category',m.category,
        'request_status',m.membership_status,
        'last_message',case
          when m.membership_status = 'accepted'
               or c.conversation_type = 'direct'
          then coalesce((
            select x.body from public.chat_messages x
            where x.conversation_id = c.id
              and (
                (c.conversation_type = 'direct' and m.membership_status = 'accepted')
                or x.created_at >= m.joined_at
              )
            order by x.created_at desc,x.id desc limit 1
          ),'')
          else ''
        end,
        'updated_at',c.updated_at
      ) as row_data,
      c.updated_at
    from public.chat_conversation_members m
    join public.chat_conversations c on c.id = m.conversation_id
    left join lateral (
      select coalesce(nullif(u.raw_user_meta_data->>'full_name',''),
                      nullif(u.raw_user_meta_data->>'name',''),
                      split_part(u.email,'@',1)) as display_name
      from public.chat_conversation_members pm
      join auth.users u on u.id = pm.user_id
      where c.conversation_type = 'direct'
        and pm.conversation_id = c.id
        and pm.user_id <> auth.uid()
      order by pm.joined_at
      limit 1
    ) peer on true
    where m.user_id = auth.uid()
      and m.membership_status <> 'declined'
      and (
        c.conversation_type = 'group'
        or not exists (
          select 1 from public.chat_conversation_members pm
          join public.chat_user_blocks b
            on (b.blocker_id = auth.uid() and b.blocked_id = pm.user_id)
            or (b.blocker_id = pm.user_id and b.blocked_id = auth.uid())
          where pm.conversation_id = c.id and pm.user_id <> auth.uid()
        )
      )
  ) q;
$$;


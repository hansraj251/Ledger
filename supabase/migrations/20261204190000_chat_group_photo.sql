-- Add group photo support. Reuses the existing chat-avatars Storage bucket.
alter table public.chat_conversations
  add column if not exists avatar_url text;

create or replace function public.chat_update_group_avatar(
  p_conversation_id uuid,
  p_avatar_url text
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_owner uuid;
  v_url text := nullif(btrim(coalesce(p_avatar_url, '')), '');
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  if v_url is not null and (length(v_url) > 1000 or v_url !~ '^https://') then
    raise exception 'Invalid group photo URL';
  end if;

  select created_by into v_owner
  from public.chat_conversations
  where id = p_conversation_id and conversation_type = 'group'
  for update;

  if v_owner is null then raise exception 'Group not found'; end if;
  if v_owner <> v_me then raise exception 'Only the group owner can change the group photo'; end if;
  if not exists (
    select 1 from public.chat_conversation_members
    where conversation_id = p_conversation_id
      and user_id = v_me and membership_status = 'accepted'
  ) then raise exception 'Accepted group membership required'; end if;

  update public.chat_conversations
  set avatar_url = v_url, updated_at = now()
  where id = p_conversation_id;
  return true;
end;
$$;

revoke all on function public.chat_update_group_avatar(uuid,text) from public, anon, authenticated;
grant execute on function public.chat_update_group_avatar(uuid,text) to authenticated;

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
      'updated_at', c.updated_at,
      'avatar_url', case when c.conversation_type = 'group' then coalesce(c.avatar_url, '') else '' end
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
  v_avatar_url text;
  v_members jsonb;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  select c.created_by,c.title,c.avatar_url into v_owner,v_title,v_avatar_url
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
    'avatar_url',coalesce(v_avatar_url,''),
    'members',v_members
  );
end;
$$;

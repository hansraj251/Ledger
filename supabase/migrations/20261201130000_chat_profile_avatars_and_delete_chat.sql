-- Expose only users already linked to the signed-in account through
-- Online Groups, owner-side Attendance staff, or accepted Supplier connections.
-- Names are taken from the corresponding feature's stored database fields.

create or replace function public.chat_get_linked_contacts()
returns jsonb
language sql
security definer
set search_path = pg_catalog, public, auth
as $$
    with me as (
        select auth.uid() as user_id
    ),
    raw_contacts as (
        -- Online Groups: only joined members with an actual auth.users link.
        select
            u.id as user_id,
            lower(u.email)::text as email,
            coalesce(
                nullif(btrim(m.member_name), ''),
                nullif(btrim(u.raw_user_meta_data ->> 'full_name'), ''),
                nullif(btrim(u.raw_user_meta_data ->> 'name'), ''),
                u.email
            )::text as display_name,
            'Online Groups'::text as source,
            1 as source_priority
        from public.cloud_groups g
        join public.cloud_group_members m on m.group_id = g.id
        join auth.users u on u.id = m.user_id
        cross join me
        where me.user_id is not null
          and m.user_id is not null
          and m.user_id <> me.user_id
          and m.status = 'joined'
          and (
              g.owner_id = me.user_id
              or exists (
                  select 1
                  from public.cloud_group_members mine
                  where mine.group_id = g.id
                    and mine.user_id = me.user_id
                    and mine.status = 'joined'
              )
          )

        union all

        -- Attendance: active staff accepted and linked to an auth user
        -- under the signed-in owner's workplace.
        select
            u.id as user_id,
            lower(u.email)::text as email,
            coalesce(nullif(btrim(s.display_name), ''), u.email)::text as display_name,
            'Attendance'::text as source,
            2 as source_priority
        from public.attendance_workplaces w
        join public.attendance_staff s on s.workplace_id = w.id
        join auth.users u on u.id = s.auth_user_id
        cross join me
        where w.owner_id = me.user_id
          and s.auth_user_id is not null
          and s.auth_user_id <> me.user_id
          and s.is_active = true
          and s.link_status = 'linked'
          and s.approval_status = 'accepted'

        union all

        -- Attendance in the other direction: when the signed-in account is
        -- the linked staff member, expose that staff member's workplace owner.
        select
            owner_user.id as user_id,
            lower(owner_user.email)::text as email,
            coalesce(
                nullif(btrim(owner_user.raw_user_meta_data ->> 'full_name'), ''),
                nullif(btrim(owner_user.raw_user_meta_data ->> 'name'), ''),
                owner_user.email
            )::text as display_name,
            'Attendance'::text as source,
            2 as source_priority
        from public.attendance_staff s
        join public.attendance_workplaces w on w.id = s.workplace_id
        join auth.users owner_user on owner_user.id = w.owner_id
        cross join me
        where s.auth_user_id = me.user_id
          and w.owner_id <> me.user_id
          and s.is_active = true
          and s.link_status = 'linked'
          and s.approval_status = 'accepted'

        union all

        -- Supplier: reuse the existing authenticated RPC so its established
        -- buyer/supplier display-name rules remain authoritative.
        select
            c.other_user_id as user_id,
            lower(c.other_email)::text as email,
            coalesce(nullif(btrim(c.other_name), ''), c.other_email)::text as display_name,
            'Supplier'::text as source,
            3 as source_priority
        from public.get_my_supplier_connections() c
        cross join me
        where c.other_user_id is not null
          and c.other_user_id <> me.user_id

        union all

        -- Any direct pair previously created by Add People remains a saved contact,
        -- even after Delete Chat hides that conversation from the inbox.
        select
            peer.id as user_id,
            lower(peer.email)::text as email,
            coalesce(
                nullif(btrim(contact_name.display_name), ''),
                nullif(btrim(peer.raw_user_meta_data ->> 'full_name'), ''),
                nullif(btrim(peer.raw_user_meta_data ->> 'name'), ''),
                peer.email
            )::text as display_name,
            'Chat'::text as source,
            4 as source_priority
        from public.chat_direct_pairs pair
        cross join me
        join auth.users peer on peer.id = case
            when pair.user_low = me.user_id then pair.user_high
            else pair.user_low
        end
        left join public.chat_contact_names contact_name
          on contact_name.owner_id = me.user_id and contact_name.contact_id = peer.id
        where me.user_id in (pair.user_low, pair.user_high)
          and peer.id <> me.user_id
    ),
    chosen as (
        select distinct on (r.user_id)
            r.user_id,
            r.email,
            r.display_name
        from raw_contacts r
        order by r.user_id, r.source_priority
    ),
    source_list as (
        select
            r.user_id,
            string_agg(distinct r.source, ', ' order by r.source) as sources
        from raw_contacts r
        group by r.user_id
    )
    select coalesce(
        jsonb_agg(
            jsonb_build_object(
                'user_id', c.user_id,
                'email', c.email,
                'display_name', c.display_name,
                'sources', s.sources
            )
            order by lower(c.display_name), lower(c.email)
        ),
        '[]'::jsonb
    )
    from chosen c
    join source_list s using (user_id);
$$;

revoke all on function public.chat_get_linked_contacts() from public, anon;
grant execute on function public.chat_get_linked_contacts() to authenticated;


-- Public profile details are returned only for accounts already connected to the caller
-- through a direct chat, a shared group, or one of the established linked-contact sources.
create or replace function public.chat_get_user_profiles(p_user_ids uuid[])
returns jsonb
language sql
security definer
set search_path = pg_catalog, auth, public
as $$
    with requested as (
        select distinct unnest(coalesce(p_user_ids, '{}'::uuid[])) as user_id
    ),
    permitted as (
        select case when p.user_low = auth.uid() then p.user_high else p.user_low end as user_id
        from public.chat_direct_pairs p
        where auth.uid() in (p.user_low, p.user_high)

        union

        select other_member.user_id
        from public.chat_conversation_members mine
        join public.chat_conversation_members other_member
          on other_member.conversation_id = mine.conversation_id
        where mine.user_id = auth.uid()
          and other_member.user_id <> auth.uid()

        union

        select (linked.contact ->> 'user_id')::uuid
        from jsonb_array_elements(public.chat_get_linked_contacts()) as linked(contact)
        where nullif(linked.contact ->> 'user_id', '') is not null
    )
    select coalesce(jsonb_agg(jsonb_build_object(
        'user_id', u.id,
        'email', coalesce(u.email, ''),
        'name', coalesce(
            nullif(btrim(u.raw_user_meta_data ->> 'full_name'), ''),
            nullif(btrim(u.raw_user_meta_data ->> 'name'), ''),
            split_part(coalesce(u.email, ''), '@', 1)
        ),
        'avatar_url', coalesce(u.raw_user_meta_data ->> 'avatar_url', ''),
        'status', coalesce(u.raw_user_meta_data ->> 'chat_status', ''),
        'about', coalesce(u.raw_user_meta_data ->> 'chat_about', '')
    ) order by lower(coalesce(u.email, ''))), '[]'::jsonb)
    from requested r
    join permitted p using (user_id)
    join auth.users u on u.id = r.user_id
    where r.user_id <> auth.uid();
$$;

revoke all on function public.chat_get_user_profiles(uuid[]) from public, anon;
grant execute on function public.chat_get_user_profiles(uuid[]) to authenticated;

-- Delete Chat hides and clears the conversation for this account, but deliberately
-- keeps chat_contact_names and the direct pair so the person remains in Contacts.
create or replace function public.chat_delete_chat(p_conversation_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_type text;
  v_status text;
begin
  if v_me is null then raise exception 'Authentication required'; end if;
  select c.conversation_type, m.membership_status
    into v_type, v_status
  from public.chat_conversations c
  join public.chat_conversation_members m
    on m.conversation_id = c.id and m.user_id = v_me
  where c.id = p_conversation_id;
  if v_type is distinct from 'direct' then raise exception 'Direct chat not found'; end if;
  if v_status is distinct from 'accepted' then raise exception 'Only accepted chats can be deleted'; end if;

  insert into public.chat_hidden_conversations(user_id, conversation_id, hidden_at)
  values (v_me, p_conversation_id, now())
  on conflict (user_id, conversation_id) do update set hidden_at = excluded.hidden_at;

  insert into public.chat_cleared_conversations(user_id, conversation_id, cleared_at)
  values (v_me, p_conversation_id, now())
  on conflict (user_id, conversation_id) do update set cleared_at = excluded.cleared_at;

  return true;
end;
$$;

revoke all on function public.chat_delete_chat(uuid) from public, anon;
grant execute on function public.chat_delete_chat(uuid) to authenticated;

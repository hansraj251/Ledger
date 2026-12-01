-- Remove a person from the current user's Chat Contacts without deleting or hiding the conversation.
-- Other feature connections (Online Groups, Attendance, Supplier) remain independent.

create table if not exists public.chat_removed_contacts (
    owner_id uuid not null references auth.users(id) on delete cascade,
    contact_id uuid not null references auth.users(id) on delete cascade,
    removed_at timestamptz not null default now(),
    primary key (owner_id, contact_id),
    check (owner_id <> contact_id)
);

alter table public.chat_removed_contacts enable row level security;
revoke all on public.chat_removed_contacts from public, anon, authenticated;

create or replace function public.chat_remove_contact(p_user_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
    v_me uuid := auth.uid();
begin
    if v_me is null then raise exception 'Authentication required'; end if;
    if p_user_id is null or p_user_id = v_me then raise exception 'Invalid contact'; end if;
    if not exists (
        select 1 from public.chat_direct_pairs p
        where v_me in (p.user_low, p.user_high)
          and p_user_id = case when p.user_low = v_me then p.user_high else p.user_low end
    ) then
        raise exception 'Chat contact not found';
    end if;
    insert into public.chat_removed_contacts(owner_id, contact_id, removed_at)
    values (v_me, p_user_id, now())
    on conflict (owner_id, contact_id) do update set removed_at = excluded.removed_at;
    return true;
end;
$$;

create or replace function public.chat_restore_contact(p_user_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
    v_me uuid := auth.uid();
begin
    if v_me is null then raise exception 'Authentication required'; end if;
    if p_user_id is null or p_user_id = v_me then raise exception 'Invalid contact'; end if;
    delete from public.chat_removed_contacts
    where owner_id = v_me and contact_id = p_user_id;
    return true;
end;
$$;

revoke all on function public.chat_remove_contact(uuid), public.chat_restore_contact(uuid)
    from public, anon, authenticated;
grant execute on function public.chat_remove_contact(uuid), public.chat_restore_contact(uuid)
    to authenticated;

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
          and not exists (
              select 1
              from public.chat_removed_contacts removed
              where removed.owner_id = me.user_id
                and removed.contact_id = peer.id
          )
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

-- Prefer the current user's private Chat contact name in the Contacts list.
-- Feature source names remain the fallback when no private name has been saved.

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
    ),
    chosen as (
        select distinct on (r.user_id)
            r.user_id,
            r.email,
            coalesce(nullif(btrim(n.display_name), ''), r.display_name)::text as display_name
        from raw_contacts r
        left join public.chat_contact_names n
          on n.owner_id = auth.uid()
         and n.contact_id = r.user_id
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

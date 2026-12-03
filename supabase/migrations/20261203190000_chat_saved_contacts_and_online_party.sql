-- Separate saved Contacts from Chat conversations and include accepted Online Party links.
-- Run this migration once in Supabase SQL Editor after the existing Ledger migrations.

begin;

create table if not exists public.chat_saved_contacts (
    owner_id uuid not null references auth.users(id) on delete cascade,
    contact_id uuid not null references auth.users(id) on delete cascade,
    display_name text not null default '',
    created_at timestamptz not null default now(),
    primary key (owner_id, contact_id),
    check (owner_id <> contact_id)
);

alter table public.chat_saved_contacts enable row level security;
revoke all on public.chat_saved_contacts from public, anon, authenticated;

-- Preserve people previously added through Add People. Old direct-chat pairs
-- become standalone saved contacts; conversations themselves remain separate.
insert into public.chat_saved_contacts(owner_id, contact_id, display_name)
select
    pairs.owner_id,
    pairs.contact_id,
    coalesce(nullif(btrim(names.display_name), ''), '')
from (
    select user_low as owner_id, user_high as contact_id
    from public.chat_direct_pairs
    union all
    select user_high as owner_id, user_low as contact_id
    from public.chat_direct_pairs
) pairs
left join public.chat_contact_names names
    on names.owner_id = pairs.owner_id
   and names.contact_id = pairs.contact_id
where not exists (
    select 1
    from public.chat_removed_contacts removed
    where removed.owner_id = pairs.owner_id
      and removed.contact_id = pairs.contact_id
)
on conflict (owner_id, contact_id) do nothing;

create or replace function public.chat_save_contact(
    p_user_id uuid,
    p_display_name text default ''
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
    v_me uuid := auth.uid();
begin
    if v_me is null then
        raise exception 'Authentication required';
    end if;

    if p_user_id is null
       or p_user_id = v_me
       or not exists (select 1 from auth.users where id = p_user_id) then
        raise exception 'Invalid contact';
    end if;

    insert into public.chat_saved_contacts(owner_id, contact_id, display_name)
    values (v_me, p_user_id, btrim(coalesce(p_display_name, '')))
    on conflict (owner_id, contact_id) do update
       set display_name = case
           when btrim(coalesce(excluded.display_name, '')) <> ''
               then btrim(excluded.display_name)
           else public.chat_saved_contacts.display_name
       end;

    delete from public.chat_removed_contacts
    where owner_id = v_me and contact_id = p_user_id;

    return true;
end;
$$;

create or replace function public.chat_remove_saved_contact(p_user_id uuid)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
    v_me uuid := auth.uid();
begin
    if v_me is null then
        raise exception 'Authentication required';
    end if;
    if p_user_id is null or p_user_id = v_me then
        raise exception 'Invalid contact';
    end if;

    delete from public.chat_saved_contacts
    where owner_id = v_me and contact_id = p_user_id;

    insert into public.chat_removed_contacts(owner_id, contact_id, removed_at)
    values (v_me, p_user_id, now())
    on conflict (owner_id, contact_id) do update
      set removed_at = excluded.removed_at;

    return true;
end;
$$;

revoke all on function public.chat_save_contact(uuid, text) from public, anon;
revoke all on function public.chat_remove_saved_contact(uuid) from public, anon;
grant execute on function public.chat_save_contact(uuid, text) to authenticated;
grant execute on function public.chat_remove_saved_contact(uuid) to authenticated;

-- Contact sources are independent of Chat. Only accepted Online Party links
-- and actual feature connections are listed here.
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
        -- Expense Groups: joined members with a real Ledger account link.
        select
            u.id as user_id,
            lower(u.email)::text as email,
            coalesce(
                nullif(btrim(m.member_name), ''),
                nullif(btrim(u.raw_user_meta_data ->> 'full_name'), ''),
                nullif(btrim(u.raw_user_meta_data ->> 'name'), ''),
                u.email
            )::text as display_name,
            'Expense Group'::text as source,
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

        -- Attendance: active, accepted and linked staff under this owner.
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

        -- Attendance in the other direction: the linked staff member sees the owner.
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

        -- Supplier: retain the established authenticated supplier-name rules.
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

        -- Online Party: only accepted connections in either direction.
        select
            other_user.id as user_id,
            lower(other_user.email)::text as email,
            coalesce(
                nullif(btrim(other_user.raw_user_meta_data ->> 'full_name'), ''),
                nullif(btrim(other_user.raw_user_meta_data ->> 'name'), ''),
                other_user.email
            )::text as display_name,
            'Online Party'::text as source,
            4 as source_priority
        from public.online_party_connections c
        cross join me
        join auth.users other_user
          on other_user.id = case
              when c.inviter_user_id = me.user_id then c.invitee_user_id
              else c.inviter_user_id
          end
        where c.status = 'accepted'
          and me.user_id is not null
          and (c.inviter_user_id = me.user_id or c.invitee_user_id = me.user_id)
          and other_user.id <> me.user_id

        union all

        -- Manually saved Contacts. This does not require or create a Chat pair.
        select
            u.id as user_id,
            lower(u.email)::text as email,
            coalesce(
                nullif(btrim(saved.display_name), ''),
                nullif(btrim(u.raw_user_meta_data ->> 'full_name'), ''),
                nullif(btrim(u.raw_user_meta_data ->> 'name'), ''),
                u.email
            )::text as display_name,
            'Contact'::text as source,
            5 as source_priority
        from public.chat_saved_contacts saved
        join auth.users u on u.id = saved.contact_id
        cross join me
        where saved.owner_id = me.user_id
          and saved.contact_id <> me.user_id
    ),
    -- A removed person is hidden only from this account's Contacts view.
    -- Attendance, Supplier, Online Party, Expense Group and Chat rows remain intact.
    visible_contacts as (
        select r.*
        from raw_contacts r
        where not exists (
            select 1
            from public.chat_removed_contacts removed
            where removed.owner_id = auth.uid()
              and removed.contact_id = r.user_id
        )
    ),
    chosen as (
        select distinct on (r.user_id)
            r.user_id,
            r.email,
            coalesce(
                nullif(btrim(n.display_name), ''),
                r.display_name
            )::text as display_name
        from visible_contacts r
        left join public.chat_contact_names n
          on n.owner_id = auth.uid()
         and n.contact_id = r.user_id
        order by r.user_id, r.source_priority
    ),
    source_list as (
        select
            r.user_id,
            string_agg(distinct r.source, ', ' order by r.source) as sources
        from visible_contacts r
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

commit;

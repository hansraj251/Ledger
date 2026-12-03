-- Show the workplace owner's Chat Profile saved contact name on Staff Attendance.
-- Reuse chat_get_linked_contacts() so the display-name precedence is identical
-- to the Contacts page (chat_contact_names.display_name first).

create or replace function public.get_my_attendance_workplace_owners()
returns table (
    workplace_id uuid,
    owner_user_id uuid,
    owner_name text,
    owner_email text
)
language sql
security definer
set search_path = pg_catalog, public, auth
as $$
    with linked_contacts as (
        select value
        from jsonb_array_elements(public.chat_get_linked_contacts()) as contacts(value)
    )
    select distinct
        w.id as workplace_id,
        w.owner_id as owner_user_id,
        coalesce(
            nullif(btrim(contact.value ->> 'display_name'), ''),
            nullif(btrim(contact.value ->> 'email'), ''),
            u.email
        )::text as owner_name,
        lower(u.email)::text as owner_email
    from public.attendance_staff s
    join public.attendance_workplaces w on w.id = s.workplace_id
    join auth.users u on u.id = w.owner_id
    join linked_contacts contact
      on contact.value ->> 'user_id' = w.owner_id::text
    where auth.uid() is not null
      and s.auth_user_id = auth.uid()
      and s.is_active = true
      and s.link_status = 'linked'
      and s.approval_status = 'accepted';
$$;

revoke all on function public.get_my_attendance_workplace_owners() from public, anon;
grant execute on function public.get_my_attendance_workplace_owners() to authenticated;

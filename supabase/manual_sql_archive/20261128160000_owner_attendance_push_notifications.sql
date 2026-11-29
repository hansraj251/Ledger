-- Notify linked staff when the workplace owner changes their attendance.
-- Owner actions are identified by the dedicated owner RPCs below. Staff self-marking
-- and GPS/BLE attendance flows are intentionally left untouched.

create or replace function public.set_owner_attendance(
    p_staff_id uuid,
    p_attendance_date date,
    p_status text
)
returns setof public.attendance_records
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_owner_id uuid := auth.uid();
    v_staff_id uuid;
    v_staff_user_id uuid;
    v_staff_name text;
    v_status text;
begin
    if v_owner_id is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;

    if p_staff_id is null or p_attendance_date is null then
        raise exception 'Staff and attendance date are required'
            using errcode = '22023';
    end if;

    if p_status is null or lower(btrim(p_status)) not in ('present', 'absent') then
        raise exception 'Status must be Present or Absent'
            using errcode = '22023';
    end if;

    v_status := lower(btrim(p_status));

    -- Verify workplace ownership and obtain the staff member's linked account.
    select s.id, s.auth_user_id, s.display_name
      into v_staff_id, v_staff_user_id, v_staff_name
      from public.attendance_staff s
      join public.attendance_workplaces w on w.id = s.workplace_id
     where s.id = p_staff_id
       and w.owner_id = v_owner_id
     for update of s;

    if not found then
        raise exception 'Staff record not found or access denied'
            using errcode = '42501';
    end if;

    insert into public.attendance_records (
        staff_id, attendance_date, marked_by_user_id, marked_at, status
    )
    values (
        v_staff_id, p_attendance_date, v_owner_id, now(), v_status
    )
    on conflict (staff_id, attendance_date)
    do update set
        status = excluded.status,
        marked_by_user_id = excluded.marked_by_user_id,
        marked_at = excluded.marked_at;

    -- Only linked staff accounts can receive push notifications.
    if v_staff_user_id is not null then
        insert into public.notification_outbox (
            event_key,
            recipient_user_id,
            notification_type,
            title,
            body,
            data
        )
        values (
            'owner_attendance:' || gen_random_uuid()::text,
            v_staff_user_id,
            'owner_attendance_updated',
            case when v_status = 'present'
                then 'Attendance marked Present'
                else 'Attendance marked Absent'
            end,
            coalesce(v_staff_name, 'Your attendance') || ' — ' ||
                case when v_status = 'present' then 'Present' else 'Absent' end ||
                ' for ' || to_char(p_attendance_date, 'DD Mon YYYY') || '.',
            jsonb_build_object(
                'type', 'owner_attendance_updated',
                'staff_id', v_staff_id,
                'attendance_date', p_attendance_date,
                'status', v_status
            )
        );
    end if;

    return query
    select r.*
      from public.attendance_records r
     where r.staff_id = v_staff_id
       and r.attendance_date = p_attendance_date;
end;
$$;

revoke all on function public.set_owner_attendance(uuid, date, text)
    from public, anon, authenticated;
grant execute on function public.set_owner_attendance(uuid, date, text)
    to authenticated;


create or replace function public.clear_owner_attendance(
    p_staff_id uuid,
    p_attendance_date date
)
returns integer
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_owner_id uuid := auth.uid();
    v_staff_id uuid;
    v_staff_user_id uuid;
    v_staff_name text;
    v_deleted integer := 0;
begin
    if v_owner_id is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;

    if p_staff_id is null or p_attendance_date is null then
        raise exception 'Staff and attendance date are required'
            using errcode = '22023';
    end if;

    -- Verify ownership and obtain the linked staff account.
    select s.id, s.auth_user_id, s.display_name
      into v_staff_id, v_staff_user_id, v_staff_name
      from public.attendance_staff s
      join public.attendance_workplaces w on w.id = s.workplace_id
     where s.id = p_staff_id
       and w.owner_id = v_owner_id
     for update of s;

    if not found then
        raise exception 'Staff record not found or access denied'
            using errcode = '42501';
    end if;

    delete from public.attendance_records r
     where r.staff_id = v_staff_id
       and r.attendance_date = p_attendance_date;

    get diagnostics v_deleted = row_count;

    -- Send Unmarked only when an attendance row was actually removed.
    if v_deleted > 0 and v_staff_user_id is not null then
        insert into public.notification_outbox (
            event_key,
            recipient_user_id,
            notification_type,
            title,
            body,
            data
        )
        values (
            'owner_attendance:' || gen_random_uuid()::text,
            v_staff_user_id,
            'owner_attendance_updated',
            'Attendance marked Unmarked',
            coalesce(v_staff_name, 'Your attendance') ||
                ' was marked Unmarked for ' ||
                to_char(p_attendance_date, 'DD Mon YYYY') || '.',
            jsonb_build_object(
                'type', 'owner_attendance_updated',
                'staff_id', v_staff_id,
                'attendance_date', p_attendance_date,
                'status', 'unmarked'
            )
        );
    end if;

    return v_deleted;
end;
$$;

revoke all on function public.clear_owner_attendance(uuid, date)
    from public, anon, authenticated;
grant execute on function public.clear_owner_attendance(uuid, date)
    to authenticated;

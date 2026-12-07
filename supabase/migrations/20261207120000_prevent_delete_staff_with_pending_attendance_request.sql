-- Prevent owner from deleting an Online Attendance staff registration
-- while that staff member has a pending attendance request.
--
-- Migration: 20261207120000_prevent_delete_staff_with_pending_attendance_request.sql
-- Purpose:
--   1. Verify the signed-in owner owns the staff registration.
--   2. Block deletion if any attendance_mark_requests row for the staff
--      registration has status = 'pending'.
--   3. Allow deletion after all requests have been approved or rejected.
--
-- Existing attendance history is deleted only after the pending-request
-- validation passes. The local Ledger staff record is not affected.

create or replace function public.delete_owner_attendance_staff(
    p_staff_id uuid
)
returns integer
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_owner_id uuid := auth.uid();
    v_staff_id uuid;
begin
    if v_owner_id is null then
        raise exception 'Authentication required'
            using errcode = '28000';
    end if;

    if p_staff_id is null then
        raise exception 'Staff ID is required'
            using errcode = '22023';
    end if;

    select s.id
      into v_staff_id
      from public.attendance_staff s
      join public.attendance_workplaces w
        on w.id = s.workplace_id
     where s.id = p_staff_id
       and w.owner_id = v_owner_id
     for update of s;

    if not found then
        raise exception 'Online attendance staff record not found or access denied'
            using errcode = '42501';
    end if;

    -- Do not delete staff while an attendance request is pending.
    if exists (
        select 1
          from public.attendance_mark_requests r
         where r.staff_id = v_staff_id
           and r.status = 'pending'
    ) then
        raise exception 'Cannot delete this staff member because an attendance request is pending. Please approve or reject the request first.'
            using errcode = '55000';
    end if;

    delete from public.attendance_records
     where staff_id = v_staff_id;

    delete from public.attendance_staff
     where id = v_staff_id;

    return 1;
end;
$$;

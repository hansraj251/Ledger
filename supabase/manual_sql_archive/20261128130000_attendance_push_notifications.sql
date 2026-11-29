-- Attendance push notifications
-- Adds two trigger-driven events to the existing notification_outbox.
-- Reuses claim_group_notifications() and send-group-notifications; no worker changes.

BEGIN;

-- 1) Notify the workplace owner when a linked staff member submits an
--    attendance request that requires owner approval.
CREATE OR REPLACE FUNCTION public.enqueue_attendance_approval_notification()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_owner_id uuid;
    v_staff_name text;
    v_workplace_id uuid;
BEGIN
    -- Only newly inserted requests awaiting approval generate a push.
    IF NEW.status IS DISTINCT FROM 'pending' THEN
        RETURN NEW;
    END IF;

    SELECT
        w.owner_id,
        s.display_name,
        s.workplace_id
    INTO
        v_owner_id,
        v_staff_name,
        v_workplace_id
    FROM public.attendance_staff AS s
    JOIN public.attendance_workplaces AS w
      ON w.id = s.workplace_id
    WHERE s.id = NEW.staff_id
      AND s.is_active IS TRUE
      AND s.link_status = 'linked'
      AND s.approval_status = 'accepted'
      AND s.auth_user_id = NEW.requested_by_user_id
    LIMIT 1;

    IF v_owner_id IS NULL OR v_owner_id = NEW.requested_by_user_id THEN
        RETURN NEW;
    END IF;

    INSERT INTO public.notification_outbox (
        event_key,
        recipient_user_id,
        notification_type,
        title,
        body,
        data
    )
    VALUES (
        'attendance_approval:' || NEW.id::text,
        v_owner_id,
        'attendance_approval_required',
        'Attendance approval required',
        COALESCE(NULLIF(v_staff_name, ''), 'A staff member')
            || ' submitted attendance for approval.',
        jsonb_build_object(
            'type', 'attendance_approval',
            'request_id', NEW.id::text,
            'staff_id', NEW.staff_id::text,
            'workplace_id', v_workplace_id::text,
            'attendance_date', NEW.attendance_date::text
        )
    )
    ON CONFLICT DO NOTHING;

    RETURN NEW;
END;
$function$;

DROP TRIGGER IF EXISTS trg_attendance_approval_notification
ON public.attendance_mark_requests;

CREATE TRIGGER trg_attendance_approval_notification
AFTER INSERT ON public.attendance_mark_requests
FOR EACH ROW
EXECUTE FUNCTION public.enqueue_attendance_approval_notification();


-- 2) Notify a verified Ledger account when a staff invitation is created,
--    or when an existing staff row genuinely re-enters the pending-invite
--    state / its invited email changes while pending.
CREATE OR REPLACE FUNCTION public.enqueue_staff_invitation_notification()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_recipient_user_id uuid;
    v_owner_id uuid;
    v_owner_name text;
BEGIN
    IF NEW.is_active IS DISTINCT FROM TRUE
       OR NEW.link_status IS DISTINCT FROM 'pending'
       OR NEW.approval_status IS DISTINCT FROM 'pending'
       OR NULLIF(lower(btrim(NEW.email_normalized)), '') IS NULL
    THEN
        RETURN NEW;
    END IF;

    -- For UPDATE, ignore routine edits unless the invitation has just
    -- re-entered pending state or the pending invitation email changed.
    IF TG_OP = 'UPDATE'
       AND OLD.is_active IS TRUE
       AND OLD.link_status = 'pending'
       AND OLD.approval_status = 'pending'
       AND OLD.email_normalized IS NOT DISTINCT FROM NEW.email_normalized
    THEN
        RETURN NEW;
    END IF;

    SELECT u.id
      INTO v_recipient_user_id
    FROM auth.users AS u
    WHERE lower(btrim(u.email)) = lower(btrim(NEW.email_normalized))
      AND u.email_confirmed_at IS NOT NULL
    ORDER BY u.created_at
    LIMIT 1;

    -- No verified Ledger account for this email means there is no FCM
    -- account to notify. The pending invitation remains available in-app.
    IF v_recipient_user_id IS NULL THEN
        RETURN NEW;
    END IF;

    SELECT
        w.owner_id,
        COALESCE(
            NULLIF(btrim(u.raw_user_meta_data ->> 'full_name'), ''),
            NULLIF(btrim(u.raw_user_meta_data ->> 'name'), ''),
            'A Ledger user'
        )
    INTO v_owner_id, v_owner_name
    FROM public.attendance_workplaces AS w
    LEFT JOIN auth.users AS u
      ON u.id = w.owner_id
    WHERE w.id = NEW.workplace_id
    LIMIT 1;

    IF v_owner_id IS NULL OR v_owner_id = v_recipient_user_id THEN
        RETURN NEW;
    END IF;

    INSERT INTO public.notification_outbox (
        event_key,
        recipient_user_id,
        notification_type,
        title,
        body,
        data
    )
    VALUES (
        'staff_invitation:' || NEW.id::text || ':' || gen_random_uuid()::text,
        v_recipient_user_id,
        'staff_invitation',
        'Attendance invitation',
        v_owner_name || ' invited you to join a staff attendance workplace.',
        jsonb_build_object(
            'type', 'staff_invitation',
            'staff_id', NEW.id::text,
            'workplace_id', NEW.workplace_id::text
        )
    )
    ON CONFLICT DO NOTHING;

    RETURN NEW;
END;
$function$;

DROP TRIGGER IF EXISTS trg_staff_invitation_notification_insert
ON public.attendance_staff;

CREATE TRIGGER trg_staff_invitation_notification_insert
AFTER INSERT ON public.attendance_staff
FOR EACH ROW
EXECUTE FUNCTION public.enqueue_staff_invitation_notification();

DROP TRIGGER IF EXISTS trg_staff_invitation_notification_update
ON public.attendance_staff;

CREATE TRIGGER trg_staff_invitation_notification_update
AFTER UPDATE OF email_normalized, link_status, approval_status, is_active
ON public.attendance_staff
FOR EACH ROW
EXECUTE FUNCTION public.enqueue_staff_invitation_notification();

COMMIT;

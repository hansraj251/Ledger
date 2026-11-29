-- Align Ledger: notify staff when attendance is approved/rejected,
-- and notify the expense requester when a group expense approval is rejected.
-- Uses the existing notification_outbox -> claim_group_notifications -> FCM worker.
-- No changes to the existing worker or claim RPC are required.

BEGIN;

-- ---------------------------------------------------------------------------
-- 1. Attendance decision notifications
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.enqueue_attendance_decision_notification()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_title text;
    v_body text;
    v_decision text;
BEGIN
    -- Only notify on the first final decision: pending -> approved/rejected.
    IF OLD.status <> 'pending'
       OR NEW.status NOT IN ('approved', 'rejected') THEN
        RETURN NEW;
    END IF;

    v_decision := NEW.status;

    IF v_decision = 'approved' THEN
        v_title := 'Attendance approved';
        v_body := 'Your attendance request has been approved.';
    ELSE
        v_title := 'Attendance rejected';
        v_body := 'Your attendance request has been rejected.';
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
        'attendance_decision:' || NEW.id::text || ':' || v_decision,
        NEW.requested_by_user_id,
        'attendance_' || v_decision,
        v_title,
        v_body,
        jsonb_build_object(
            -- Keep this type so the existing Android notification tap
            -- handler opens the Attendance screen.
            'type', 'attendance_approval',
            'decision', v_decision,
            'request_id', NEW.id,
            'staff_id', NEW.staff_id,
            'workplace_id', (
                SELECT s.workplace_id
                FROM public.attendance_staff s
                WHERE s.id = NEW.staff_id
            ),
            'attendance_date', NEW.attendance_date
        )
    )
    ON CONFLICT DO NOTHING;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_attendance_decision_notification
    ON public.attendance_mark_requests;

CREATE TRIGGER trg_attendance_decision_notification
AFTER UPDATE OF status ON public.attendance_mark_requests
FOR EACH ROW
WHEN (OLD.status IS DISTINCT FROM NEW.status)
EXECUTE FUNCTION public.enqueue_attendance_decision_notification();


-- ---------------------------------------------------------------------------
-- 2. Group expense rejection notifications
-- Covers add/edit/delete approval requests because they share these tables.
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.enqueue_group_expense_rejection_notification()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_request public.cloud_group_expense_approval_requests%ROWTYPE;
    v_body text;
BEGIN
    -- Only notify on pending -> rejected for an approval row.
    IF OLD.approval_status <> 'pending'
       OR NEW.approval_status <> 'rejected' THEN
        RETURN NEW;
    END IF;

    SELECT r.*
      INTO v_request
      FROM public.cloud_group_expense_approval_requests r
     WHERE r.id = NEW.request_id
       AND r.group_id = NEW.group_id;

    IF NOT FOUND OR v_request.created_by IS NULL THEN
        RETURN NEW;
    END IF;

    v_body := CASE v_request.request_type
        WHEN 'edit' THEN 'Your group expense edit request was rejected.'
        WHEN 'delete' THEN 'Your group expense delete request was rejected.'
        ELSE 'Your group expense request was rejected.'
    END;

    INSERT INTO public.notification_outbox (
        event_key,
        recipient_user_id,
        notification_type,
        title,
        body,
        data
    )
    VALUES (
        'group_expense_rejected:' || NEW.request_id::text || ':' ||
            NEW.revision::text || ':' || NEW.member_id::text,
        v_request.created_by,
        'group_expense_rejected',
        'Group expense rejected',
        v_body,
        jsonb_build_object(
            'type', 'group_expense_rejected',
            'group_id', NEW.group_id,
            'request_id', NEW.request_id,
            'request_type', v_request.request_type,
            'rejected_by', NEW.responded_by,
            'rejection_note', NEW.rejection_note
        )
    )
    ON CONFLICT DO NOTHING;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_group_expense_rejection_notification
    ON public.cloud_group_expense_approvals;

CREATE TRIGGER trg_group_expense_rejection_notification
AFTER UPDATE OF approval_status ON public.cloud_group_expense_approvals
FOR EACH ROW
WHEN (
    OLD.approval_status IS DISTINCT FROM NEW.approval_status
    AND OLD.approval_status = 'pending'
    AND NEW.approval_status = 'rejected'
)
EXECUTE FUNCTION public.enqueue_group_expense_rejection_notification();

COMMIT;

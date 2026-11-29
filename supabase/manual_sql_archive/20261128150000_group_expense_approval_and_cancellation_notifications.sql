-- Align Ledger: notify expense requester on each member approval,
-- and notify all involved approvers when requester cancels before final approval.
-- Uses existing notification_outbox and FCM worker.

BEGIN;

-- ---------------------------------------------------------------------------
-- 1. Notify the request creator for every individual member approval.
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.enqueue_group_expense_member_approved_notification()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_request public.cloud_group_expense_approval_requests%ROWTYPE;
    v_recipient uuid;
BEGIN
    IF OLD.approval_status <> 'pending'
       OR NEW.approval_status <> 'approved' THEN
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

    -- Do not send a push to the requester themselves.
    v_recipient := v_request.created_by;

    INSERT INTO public.notification_outbox (
        event_key,
        recipient_user_id,
        notification_type,
        title,
        body,
        data
    )
    VALUES (
        'group_expense_member_approved:' || NEW.request_id::text || ':' ||
            NEW.revision::text || ':' || NEW.member_id::text,
        v_recipient,
        'group_expense_member_approved',
        'Expense request approved',
        COALESCE(NULLIF(btrim(NEW.member_name_snapshot), ''), 'A group member')
            || ' approved your expense request.',
        jsonb_build_object(
            'type', 'group_expense_member_approved',
            'group_id', NEW.group_id,
            'request_id', NEW.request_id,
            'request_type', v_request.request_type,
            'revision', NEW.revision,
            'approved_member_id', NEW.member_id,
            'approved_member_name', NEW.member_name_snapshot
        )
    )
    ON CONFLICT DO NOTHING;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_group_expense_member_approved_notification
    ON public.cloud_group_expense_approvals;

CREATE TRIGGER trg_group_expense_member_approved_notification
AFTER UPDATE OF approval_status ON public.cloud_group_expense_approvals
FOR EACH ROW
WHEN (
    OLD.approval_status IS DISTINCT FROM NEW.approval_status
    AND OLD.approval_status = 'pending'
    AND NEW.approval_status = 'approved'
)
EXECUTE FUNCTION public.enqueue_group_expense_member_approved_notification();


-- ---------------------------------------------------------------------------
-- 2. Notify every approver involved in the current revision when the creator
--    cancels a request while its status is pending/changes_required.
--    Includes members who already approved as well as those still pending.
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.enqueue_group_expense_cancelled_notification()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_approval record;
BEGIN
    IF OLD.status NOT IN ('pending', 'changes_required')
       OR NEW.status <> 'cancelled' THEN
        RETURN NEW;
    END IF;

    FOR v_approval IN
        SELECT
            a.member_id,
            a.member_name_snapshot,
            a.revision,
            m.user_id
        FROM public.cloud_group_expense_approvals a
        JOIN public.cloud_group_members m
          ON m.id = a.member_id
         AND m.group_id = a.group_id
        WHERE a.request_id = NEW.id
          AND a.group_id = NEW.group_id
          AND a.revision = NEW.revision
          AND m.status = 'joined'
          AND m.user_id IS NOT NULL
          AND m.user_id <> NEW.created_by
    LOOP
        INSERT INTO public.notification_outbox (
            event_key,
            recipient_user_id,
            notification_type,
            title,
            body,
            data
        )
        VALUES (
            'group_expense_cancelled:' || NEW.id::text || ':' ||
                NEW.revision::text || ':' || v_approval.member_id::text,
            v_approval.user_id,
            'group_expense_cancelled',
            'Expense request cancelled',
            'The requester cancelled the expense request.',
            jsonb_build_object(
                'type', 'group_expense_cancelled',
                'group_id', NEW.group_id,
                'request_id', NEW.id,
                'request_type', NEW.request_type,
                'revision', v_approval.revision
            )
        )
        ON CONFLICT DO NOTHING;
    END LOOP;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_group_expense_cancelled_notification
    ON public.cloud_group_expense_approval_requests;

CREATE TRIGGER trg_group_expense_cancelled_notification
AFTER UPDATE OF status ON public.cloud_group_expense_approval_requests
FOR EACH ROW
WHEN (
    OLD.status IS DISTINCT FROM NEW.status
    AND OLD.status IN ('pending', 'changes_required')
    AND NEW.status = 'cancelled'
)
EXECUTE FUNCTION public.enqueue_group_expense_cancelled_notification();

COMMIT;

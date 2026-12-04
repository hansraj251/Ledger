-- Align Property Phase 6: in-app notifications and scheduled listing lifecycle.
-- Apply once in Production after the original marketplace migration.

BEGIN;

CREATE TABLE IF NOT EXISTS public.property_notifications (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    recipient_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    type text NOT NULL CHECK (type IN (
        'approval_required',
        'approved',
        'rejected',
        'expired',
        'expiry_reminder',
        'report_received'
    )),
    title text NOT NULL,
    body text NOT NULL,
    data jsonb NOT NULL DEFAULT '{}'::jsonb
        CHECK (jsonb_typeof(data) = 'object'),
    dedupe_key text,
    created_at timestamptz NOT NULL DEFAULT now(),
    read_at timestamptz
);

CREATE INDEX IF NOT EXISTS property_notifications_recipient_created_idx
    ON public.property_notifications(recipient_user_id, created_at DESC);

CREATE UNIQUE INDEX IF NOT EXISTS property_notifications_dedupe_uidx
    ON public.property_notifications(dedupe_key)
    WHERE dedupe_key IS NOT NULL;

ALTER TABLE public.property_notifications ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.property_notifications FROM PUBLIC, anon, authenticated;
GRANT SELECT ON public.property_notifications TO authenticated;
GRANT UPDATE (read_at) ON public.property_notifications TO authenticated;

DROP POLICY IF EXISTS property_notifications_select_own ON public.property_notifications;
CREATE POLICY property_notifications_select_own
    ON public.property_notifications
    FOR SELECT TO authenticated
    USING (recipient_user_id = auth.uid());

DROP POLICY IF EXISTS property_notifications_mark_own_read ON public.property_notifications;
CREATE POLICY property_notifications_mark_own_read
    ON public.property_notifications
    FOR UPDATE TO authenticated
    USING (recipient_user_id = auth.uid())
    WITH CHECK (recipient_user_id = auth.uid());

CREATE OR REPLACE FUNCTION public.enqueue_property_notification(
    p_recipient_user_id uuid,
    p_type text,
    p_title text,
    p_body text,
    p_data jsonb DEFAULT '{}'::jsonb,
    p_dedupe_key text DEFAULT NULL
)
RETURNS void
LANGUAGE sql
SECURITY DEFINER
SET search_path = ''
AS $function$
    INSERT INTO public.property_notifications(
        recipient_user_id, type, title, body, data, dedupe_key
    )
    SELECT p_recipient_user_id, p_type, p_title, p_body,
           COALESCE(p_data, '{}'::jsonb), p_dedupe_key
    WHERE p_recipient_user_id IS NOT NULL
    ON CONFLICT (dedupe_key) WHERE dedupe_key IS NOT NULL DO NOTHING;
$function$;

REVOKE ALL ON FUNCTION public.enqueue_property_notification(uuid,text,text,text,jsonb,text)
    FROM PUBLIC, anon, authenticated;

CREATE OR REPLACE FUNCTION public.notify_property_lifecycle_change()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_admin record;
BEGIN
    IF NEW.status IS NOT DISTINCT FROM OLD.status THEN
        RETURN NEW;
    END IF;

    IF NEW.status = 'pending_approval' THEN
        FOR v_admin IN
            SELECT a.user_id
            FROM public.property_admins AS a
            WHERE a.is_active = true
        LOOP
            PERFORM public.enqueue_property_notification(
                v_admin.user_id,
                'approval_required',
                'Property approval required',
                'A new property listing is waiting for your review.',
                jsonb_build_object('property_id', NEW.id),
                'property:approval-required:' || NEW.id::text
            );
        END LOOP;

    ELSIF OLD.status = 'pending_approval' AND NEW.status = 'active' THEN
        PERFORM public.enqueue_property_notification(
            NEW.publisher_user_id,
            'approved',
            'Property approved',
            'Your property "' || NEW.title || '" is approved and now visible in Explore.',
            jsonb_build_object('property_id', NEW.id),
            'property:approved:' || NEW.id::text || ':' || COALESCE(NEW.reviewed_at::text, now()::text)
        );

    ELSIF OLD.status = 'pending_approval' AND NEW.status = 'rejected' THEN
        PERFORM public.enqueue_property_notification(
            NEW.publisher_user_id,
            'rejected',
            'Property needs changes',
            'Your property "' || NEW.title || '" was rejected. Reason: ' ||
                COALESCE(NULLIF(NEW.rejection_reason, ''), 'Please review the listing and resubmit.'),
            jsonb_build_object('property_id', NEW.id, 'reason', NEW.rejection_reason),
            'property:rejected:' || NEW.id::text || ':' || COALESCE(NEW.reviewed_at::text, now()::text)
        );

    ELSIF OLD.status = 'active' AND NEW.status = 'expired' THEN
        PERFORM public.enqueue_property_notification(
            NEW.publisher_user_id,
            'expired',
            'Property listing expired',
            'Your property "' || NEW.title || '" has expired. Renew it from My Properties if it is still available.',
            jsonb_build_object('property_id', NEW.id),
            'property:expired:' || NEW.id::text || ':' || COALESCE(NEW.expires_at::text, now()::text)
        );
    END IF;

    RETURN NEW;
END;
$function$;

REVOKE ALL ON FUNCTION public.notify_property_lifecycle_change()
    FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_notify_property_lifecycle_change ON public.properties;
CREATE TRIGGER trg_notify_property_lifecycle_change
AFTER UPDATE OF status ON public.properties
FOR EACH ROW
EXECUTE FUNCTION public.notify_property_lifecycle_change();

CREATE OR REPLACE FUNCTION public.notify_property_report_received()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_admin record;
BEGIN
    FOR v_admin IN
        SELECT a.user_id
        FROM public.property_admins AS a
        WHERE a.is_active = true
    LOOP
        PERFORM public.enqueue_property_notification(
            v_admin.user_id,
            'report_received',
            'Property report received',
            'A property listing has been reported and needs moderation.',
            jsonb_build_object('property_id', NEW.property_id, 'report_id', NEW.id),
            'property:report:' || NEW.id::text || ':' || v_admin.user_id::text
        );
    END LOOP;
    RETURN NEW;
END;
$function$;

REVOKE ALL ON FUNCTION public.notify_property_report_received()
    FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_notify_property_report_received ON public.property_reports;
CREATE TRIGGER trg_notify_property_report_received
AFTER INSERT ON public.property_reports
FOR EACH ROW
EXECUTE FUNCTION public.notify_property_report_received();

-- Daily reminder window. A unique key prevents duplicate reminders for one
-- listing's current expiry date even if the maintenance job is retried.
CREATE OR REPLACE FUNCTION public.property_enqueue_expiry_reminders()
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_count integer;
BEGIN
    INSERT INTO public.property_notifications(
        recipient_user_id, type, title, body, data, dedupe_key
    )
    SELECT
        p.publisher_user_id,
        'expiry_reminder',
        'Property listing expires soon',
        'Your property "' || p.title || '" expires within 7 days. Renew it if it is still available.',
        jsonb_build_object('property_id', p.id, 'expires_at', p.expires_at),
        'property:expiry-reminder:' || p.id::text || ':' || p.expires_at::date::text
    FROM public.properties AS p
    WHERE p.status = 'active'
      AND p.expires_at > now()
      AND p.expires_at <= now() + interval '7 days'
    ON CONFLICT (dedupe_key) WHERE dedupe_key IS NOT NULL DO NOTHING;

    GET DIAGNOSTICS v_count = ROW_COUNT;
    RETURN v_count;
END;
$function$;

REVOKE ALL ON FUNCTION public.property_enqueue_expiry_reminders()
    FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.property_enqueue_expiry_reminders()
    TO service_role;

CREATE OR REPLACE FUNCTION public.property_daily_maintenance()
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
    PERFORM public.property_expire_listings();
    PERFORM public.property_enqueue_expiry_reminders();
END;
$function$;

REVOKE ALL ON FUNCTION public.property_daily_maintenance()
    FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.property_daily_maintenance()
    TO service_role;

-- If pg_cron is already enabled, install/refresh one daily UTC job.
-- If it is not enabled, the migration remains valid; enable pg_cron and run
-- the scheduling statement documented in README_PHASE6.txt.
DO $block$
BEGIN
    IF to_regclass('cron.job') IS NOT NULL THEN
        EXECUTE $sql$
            SELECT cron.unschedule(jobid)
            FROM cron.job
            WHERE jobname = 'align-property-daily-maintenance'
        $sql$;
        EXECUTE $sql$
            SELECT cron.schedule(
                'align-property-daily-maintenance',
                '0 2 * * *',
                'SELECT public.property_daily_maintenance();'
            )
        $sql$;
    END IF;
END;
$block$;

COMMIT;

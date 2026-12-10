BEGIN;

-- =========================================================
-- 1. PROPERTY PUSH OUTBOX
-- Existing property_notifications remains the in-app source.
-- =========================================================

CREATE TABLE IF NOT EXISTS public.property_notification_outbox (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    recipient_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    title text NOT NULL,
    body text NOT NULL,
    data jsonb NOT NULL DEFAULT '{}'::jsonb
        CHECK (jsonb_typeof(data) = 'object'),
    dedupe_key text NOT NULL UNIQUE,
    status text NOT NULL DEFAULT 'pending'
        CHECK (status IN ('pending','processing','sent','failed')),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    last_error text,
    created_at timestamptz NOT NULL DEFAULT now(),
    locked_at timestamptz,
    processed_at timestamptz
);

CREATE INDEX IF NOT EXISTS property_push_outbox_pending_idx
ON public.property_notification_outbox(created_at)
WHERE status IN ('pending','processing');

ALTER TABLE public.property_notification_outbox ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.property_notification_outbox
FROM PUBLIC, anon, authenticated;
GRANT ALL ON public.property_notification_outbox TO service_role;


-- Mirror every in-app Property notification into push outbox.
-- This also covers expiry reminders inserted directly by the scheduler.

CREATE OR REPLACE FUNCTION public.enqueue_property_push_from_inapp()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
    INSERT INTO public.property_notification_outbox (
        recipient_user_id,
        title,
        body,
        data,
        dedupe_key
    )
    VALUES (
        NEW.recipient_user_id,
        NEW.title,
        NEW.body,
        COALESCE(NEW.data, '{}'::jsonb)
            || jsonb_build_object(
                'type', NEW.type,
                'property_notification_id', NEW.id
            ),
        'property-push:' || COALESCE(NEW.dedupe_key, NEW.id::text)
    )
    ON CONFLICT (dedupe_key) DO NOTHING;

    RETURN NEW;
END;
$function$;

REVOKE ALL ON FUNCTION public.enqueue_property_push_from_inapp()
FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_property_notification_push
ON public.property_notifications;

CREATE TRIGGER trg_property_notification_push
AFTER INSERT ON public.property_notifications
FOR EACH ROW
EXECUTE FUNCTION public.enqueue_property_push_from_inapp();


-- =========================================================
-- 2. SERVICE PUSH OUTBOX
-- =========================================================

CREATE TABLE IF NOT EXISTS public.service_notification_outbox (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    recipient_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    title text NOT NULL,
    body text NOT NULL,
    data jsonb NOT NULL DEFAULT '{}'::jsonb
        CHECK (jsonb_typeof(data) = 'object'),
    dedupe_key text NOT NULL UNIQUE,
    status text NOT NULL DEFAULT 'pending'
        CHECK (status IN ('pending','processing','sent','failed')),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    last_error text,
    created_at timestamptz NOT NULL DEFAULT now(),
    locked_at timestamptz,
    processed_at timestamptz
);

CREATE INDEX IF NOT EXISTS service_push_outbox_pending_idx
ON public.service_notification_outbox(created_at)
WHERE status IN ('pending','processing');

ALTER TABLE public.service_notification_outbox ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.service_notification_outbox
FROM PUBLIC, anon, authenticated;
GRANT ALL ON public.service_notification_outbox TO service_role;


-- =========================================================
-- 3. SERVICE LISTING MODERATION PUSH TRIGGER
-- =========================================================

CREATE OR REPLACE FUNCTION public.enqueue_service_moderation_push()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_admin record;
    v_event_key text;
    v_notify_admins boolean := false;
BEGIN
    IF TG_OP = 'INSERT' THEN
        v_notify_admins :=
            NEW.status = 'pending_approval'
            AND NEW.deleted_at IS NULL;

    ELSIF TG_OP = 'UPDATE' THEN
        v_notify_admins :=
            NEW.status = 'pending_approval'
            AND OLD.status IS DISTINCT FROM 'pending_approval'
            AND NEW.deleted_at IS NULL;
    END IF;

    -- Notify active Service Admins.
    IF v_notify_admins THEN
        v_event_key :=
            'service-review:' || NEW.id::text || ':' ||
            NEW.updated_at::text;

        FOR v_admin IN
            SELECT a.user_id
            FROM public.service_admins a
            WHERE a.is_active = true
        LOOP
            INSERT INTO public.service_notification_outbox (
                recipient_user_id, title, body, data, dedupe_key
            )
            VALUES (
                v_admin.user_id,
                'Service approval required',
                'A Service Listing is waiting for your review.',
                jsonb_build_object(
                    'type', 'service_approval_required',
                    'service_id', NEW.id,
                    'route', 'service_admin'
                ),
                v_event_key || ':' || v_admin.user_id::text
            )
            ON CONFLICT (dedupe_key) DO NOTHING;
        END LOOP;
    END IF;

    -- Owner notifications are only generated for UPDATE operations.
    IF TG_OP = 'UPDATE' THEN

        IF OLD.status = 'pending_approval'
           AND NEW.status = 'active'
           AND NEW.deleted_at IS NULL
        THEN
            INSERT INTO public.service_notification_outbox (
                recipient_user_id, title, body, data, dedupe_key
            )
            VALUES (
                NEW.owner_user_id,
                'Service approved',
                'Your Service Listing has been approved and is now active.',
                jsonb_build_object(
                    'type', 'service_approved',
                    'service_id', NEW.id,
                    'route', 'service_detail'
                ),
                'service-approved:' || NEW.id::text || ':' ||
                    NEW.reviewed_at::text
            )
            ON CONFLICT (dedupe_key) DO NOTHING;
        END IF;

        IF OLD.status = 'pending_approval'
           AND NEW.status = 'rejected'
           AND NEW.deleted_at IS NULL
        THEN
            INSERT INTO public.service_notification_outbox (
                recipient_user_id, title, body, data, dedupe_key
            )
            VALUES (
                NEW.owner_user_id,
                'Service not approved',
                'Your Service Listing was not approved. Please check the reason in the app.',
                jsonb_build_object(
                    'type', 'service_rejected',
                    'service_id', NEW.id,
                    'reason', COALESCE(NEW.rejection_reason, ''),
                    'route', 'service_detail'
                ),
                'service-rejected:' || NEW.id::text || ':' ||
                    NEW.reviewed_at::text
            )
            ON CONFLICT (dedupe_key) DO NOTHING;
        END IF;

    END IF;

    RETURN NEW;
END;
$function$;

REVOKE ALL ON FUNCTION public.enqueue_service_moderation_push()
FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_service_moderation_push
ON public.service_listings;

DROP TRIGGER IF EXISTS trg_service_moderation_push_insert
ON public.service_listings;

DROP TRIGGER IF EXISTS trg_service_moderation_push_update
ON public.service_listings;

CREATE TRIGGER trg_service_moderation_push_insert
AFTER INSERT ON public.service_listings
FOR EACH ROW
EXECUTE FUNCTION public.enqueue_service_moderation_push();

CREATE TRIGGER trg_service_moderation_push_update
AFTER UPDATE ON public.service_listings
FOR EACH ROW
EXECUTE FUNCTION public.enqueue_service_moderation_push();


-- =========================================================
-- 4. SECURE CLAIM FUNCTION: PROPERTY
-- Only service_role can claim events.
-- =========================================================

CREATE OR REPLACE FUNCTION public.claim_property_notifications(
    p_batch_size integer DEFAULT 50
)
RETURNS SETOF public.property_notification_outbox
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
    IF COALESCE(auth.role(), '') <> 'service_role' THEN
        RAISE EXCEPTION 'Service role required';
    END IF;

    RETURN QUERY
    WITH picked AS (
        SELECT o.id
        FROM public.property_notification_outbox o
        WHERE o.status = 'pending'
           OR (
               o.status = 'processing'
               AND (
                o.locked_at IS NULL
                OR o.locked_at < now() - interval '5 minutes'
            )
           )
        ORDER BY o.created_at
        FOR UPDATE SKIP LOCKED
        LIMIT LEAST(GREATEST(COALESCE(p_batch_size, 50), 1), 200)
    )
    UPDATE public.property_notification_outbox o
    SET status = 'processing',
        attempts = o.attempts + 1,
        locked_at = now()
    FROM picked
    WHERE o.id = picked.id
    RETURNING o.*;
END;
$function$;

REVOKE ALL ON FUNCTION public.claim_property_notifications(integer)
FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.claim_property_notifications(integer)
TO service_role;


-- =========================================================
-- 5. SECURE CLAIM FUNCTION: SERVICES
-- =========================================================

CREATE OR REPLACE FUNCTION public.claim_service_notifications(
    p_batch_size integer DEFAULT 50
)
RETURNS SETOF public.service_notification_outbox
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
    IF COALESCE(auth.role(), '') <> 'service_role' THEN
        RAISE EXCEPTION 'Service role required';
    END IF;

    RETURN QUERY
    WITH picked AS (
        SELECT o.id
        FROM public.service_notification_outbox o
        WHERE o.status = 'pending'
           OR (
               o.status = 'processing'
               AND (
                o.locked_at IS NULL
                OR o.locked_at < now() - interval '5 minutes'
            )
           )
        ORDER BY o.created_at
        FOR UPDATE SKIP LOCKED
        LIMIT LEAST(GREATEST(COALESCE(p_batch_size, 50), 1), 200)
    )
    UPDATE public.service_notification_outbox o
    SET status = 'processing',
        attempts = o.attempts + 1,
        locked_at = now()
    FROM picked
    WHERE o.id = picked.id
    RETURNING o.*;
END;
$function$;

REVOKE ALL ON FUNCTION public.claim_service_notifications(integer)
FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.claim_service_notifications(integer)
TO service_role;

COMMIT;

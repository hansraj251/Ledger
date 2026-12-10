BEGIN;

-- =========================================================
-- Align Ledger notification worker hardening
-- Additive correction; does not rewrite the already-applied
-- 20261210160000 / 20261210170000 migrations.
-- =========================================================

-- Parent lease metadata. Group queue did not previously have locked_at.
ALTER TABLE public.notification_outbox
    ADD COLUMN IF NOT EXISTS locked_at timestamptz,
    ADD COLUMN IF NOT EXISTS claim_token uuid,
    ADD COLUMN IF NOT EXISTS next_attempt_at timestamptz;

ALTER TABLE public.supplier_notification_outbox
    ADD COLUMN IF NOT EXISTS claim_token uuid,
    ADD COLUMN IF NOT EXISTS next_attempt_at timestamptz;

ALTER TABLE public.online_party_notification_outbox
    ADD COLUMN IF NOT EXISTS claim_token uuid,
    ADD COLUMN IF NOT EXISTS next_attempt_at timestamptz;

ALTER TABLE public.chat_notification_outbox
    ADD COLUMN IF NOT EXISTS claim_token uuid,
    ADD COLUMN IF NOT EXISTS next_attempt_at timestamptz;

ALTER TABLE public.property_notification_outbox
    ADD COLUMN IF NOT EXISTS claim_token uuid,
    ADD COLUMN IF NOT EXISTS next_attempt_at timestamptz;

ALTER TABLE public.service_notification_outbox
    ADD COLUMN IF NOT EXISTS claim_token uuid,
    ADD COLUMN IF NOT EXISTS next_attempt_at timestamptz;

-- Device delivery snapshots the exact token being attempted.
ALTER TABLE public.notification_device_deliveries
    ADD COLUMN IF NOT EXISTS fcm_token text,
    ADD COLUMN IF NOT EXISTS next_attempt_at timestamptz;

CREATE INDEX IF NOT EXISTS notification_device_deliveries_retry_idx
ON public.notification_device_deliveries
    (source_table, event_id, next_attempt_at)
WHERE status = 'pending';

CREATE INDEX IF NOT EXISTS notification_parent_group_claim_idx
ON public.notification_outbox (next_attempt_at, created_at)
WHERE status IN ('pending', 'processing');

CREATE INDEX IF NOT EXISTS notification_parent_supplier_claim_idx
ON public.supplier_notification_outbox (next_attempt_at, created_at)
WHERE status IN ('pending', 'processing');

CREATE INDEX IF NOT EXISTS notification_parent_online_party_claim_idx
ON public.online_party_notification_outbox (next_attempt_at, created_at)
WHERE status IN ('pending', 'processing');

CREATE INDEX IF NOT EXISTS notification_parent_chat_claim_idx
ON public.chat_notification_outbox (next_attempt_at, created_at)
WHERE status IN ('pending', 'processing');

CREATE INDEX IF NOT EXISTS notification_parent_property_claim_idx
ON public.property_notification_outbox (next_attempt_at, created_at)
WHERE status IN ('pending', 'processing');

CREATE INDEX IF NOT EXISTS notification_parent_service_claim_idx
ON public.service_notification_outbox (next_attempt_at, created_at)
WHERE status IN ('pending', 'processing');

-- =========================================================
-- Seed / refresh pending device rows with the current token.
-- Processing and terminal rows are never mutated by seeding.
-- =========================================================

CREATE OR REPLACE FUNCTION public.seed_notification_device_deliveries(
    p_source_table text,
    p_event_id uuid,
    p_recipient_user_id uuid
)
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_inserted integer;
BEGIN
    IF COALESCE(auth.role(), '') <> 'service_role' THEN
        RAISE EXCEPTION 'Service role required';
    END IF;

    IF p_source_table NOT IN (
        'notification_outbox',
        'supplier_notification_outbox',
        'online_party_notification_outbox',
        'chat_notification_outbox',
        'property_notification_outbox',
        'service_notification_outbox'
    ) THEN
        RAISE EXCEPTION 'Invalid notification source';
    END IF;

    INSERT INTO public.notification_device_deliveries AS existing (
        source_table,
        event_id,
        recipient_user_id,
        device_id,
        fcm_token
    )
    SELECT
        p_source_table,
        p_event_id,
        p_recipient_user_id,
        t.id,
        t.fcm_token
    FROM public.user_fcm_tokens t
    WHERE t.user_id = p_recipient_user_id
      AND t.is_active = true
      AND t.fcm_token IS NOT NULL
      AND t.fcm_token <> ''
    ON CONFLICT (source_table, event_id, device_id)
    DO UPDATE SET
        recipient_user_id = EXCLUDED.recipient_user_id,
        fcm_token = EXCLUDED.fcm_token
    WHERE existing.status = 'pending';

    GET DIAGNOSTICS v_inserted = ROW_COUNT;
    RETURN v_inserted;
END;
$function$;

REVOKE ALL ON FUNCTION
    public.seed_notification_device_deliveries(text, uuid, uuid)
FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION
    public.seed_notification_device_deliveries(text, uuid, uuid)
TO service_role;

-- =========================================================
-- Claim device deliveries using the token snapshot.
-- Retry backoff is enforced by next_attempt_at.
-- =========================================================

DROP FUNCTION IF EXISTS public.claim_notification_device_deliveries(text, uuid, integer);

CREATE FUNCTION public.claim_notification_device_deliveries(
    p_source_table text,
    p_event_id uuid,
    p_batch_size integer DEFAULT 200
)
RETURNS TABLE (
    delivery_id uuid,
    device_id uuid,
    fcm_token text,
    attempts integer,
    claim_token uuid
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
    IF COALESCE(auth.role(), '') <> 'service_role' THEN
        RAISE EXCEPTION 'Service role required';
    END IF;

    IF p_source_table NOT IN (
        'notification_outbox',
        'supplier_notification_outbox',
        'online_party_notification_outbox',
        'chat_notification_outbox',
        'property_notification_outbox',
        'service_notification_outbox'
    ) THEN
        RAISE EXCEPTION 'Invalid notification source';
    END IF;

    -- Mark rows terminal when the device has no active token.
    -- A rotated token remains active on the same device_id and is
    -- therefore picked up below instead of being failed here.
    UPDATE public.notification_device_deliveries d
       SET status = 'failed',
           last_error = 'FCM device token is no longer active',
           processed_at = now(),
           locked_at = NULL,
           claim_token = NULL,
           next_attempt_at = NULL
     WHERE d.source_table = p_source_table
       AND d.event_id = p_event_id
       AND d.status IN ('pending', 'processing')
       AND (
           d.status = 'pending'
           OR d.locked_at IS NULL
           OR d.locked_at < now() - interval '5 minutes'
       )
       AND NOT EXISTS (
           SELECT 1
           FROM public.user_fcm_tokens t
           WHERE t.id = d.device_id
             AND t.user_id = d.recipient_user_id
             AND t.is_active = true
             AND t.fcm_token IS NOT NULL
             AND t.fcm_token <> ''
       );

    -- A worker that died during its eighth attempt must not strand
    -- a processing row forever.
    UPDATE public.notification_device_deliveries d
       SET status = 'failed',
           last_error = COALESCE(
               d.last_error,
               'Maximum delivery attempts reached after worker interruption'
           ),
           locked_at = NULL,
           processed_at = now(),
           claim_token = NULL,
           next_attempt_at = NULL
     WHERE d.source_table = p_source_table
       AND d.event_id = p_event_id
       AND d.status = 'processing'
       AND d.attempts >= 8
       AND (
           d.locked_at IS NULL
           OR d.locked_at < now() - interval '5 minutes'
       );

    RETURN QUERY
    WITH picked AS (
        SELECT d.id, t.fcm_token AS current_fcm_token
        FROM public.notification_device_deliveries d
        JOIN public.user_fcm_tokens t
          ON t.id = d.device_id
         AND t.user_id = d.recipient_user_id
         AND t.is_active = true
         AND t.fcm_token IS NOT NULL
         AND t.fcm_token <> ''
        WHERE d.source_table = p_source_table
          AND d.event_id = p_event_id
          AND d.attempts < 8
          AND (
              (
                  d.status = 'pending'
                  AND (
                      d.next_attempt_at IS NULL
                      OR d.next_attempt_at <= now()
                  )
              )
              OR (
                  d.status = 'processing'
                  AND (
                      d.locked_at IS NULL
                      OR d.locked_at < now() - interval '5 minutes'
                  )
              )
          )
        ORDER BY d.created_at
        FOR UPDATE OF d SKIP LOCKED
        LIMIT LEAST(GREATEST(COALESCE(p_batch_size, 200), 1), 500)
    )
    UPDATE public.notification_device_deliveries d
       SET status = 'processing',
           fcm_token = p.current_fcm_token,
           attempts = d.attempts + 1,
           locked_at = now(),
           claim_token = gen_random_uuid(),
           next_attempt_at = NULL,
           last_error = NULL
      FROM picked p
     WHERE d.id = p.id
    RETURNING
        d.id,
        d.device_id,
        d.fcm_token,
        d.attempts,
        d.claim_token;
END;
$function$;

REVOKE ALL ON FUNCTION
    public.claim_notification_device_deliveries(text, uuid, integer)
FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION
    public.claim_notification_device_deliveries(text, uuid, integer)
TO service_role;

-- =========================================================
-- Complete a device attempt atomically.
-- If the token rotated during the attempt, retry using the
-- current token rather than deactivating the rotated token.
-- =========================================================

CREATE OR REPLACE FUNCTION public.complete_notification_device_delivery(
    p_delivery_id uuid,
    p_claim_token uuid,
    p_success boolean,
    p_invalid_token boolean,
    p_error text
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_delivery public.notification_device_deliveries%ROWTYPE;
    v_current_token text;
    v_retry_seconds integer;
BEGIN
    IF COALESCE(auth.role(), '') <> 'service_role' THEN
        RAISE EXCEPTION 'Service role required';
    END IF;

    SELECT d.*
      INTO v_delivery
      FROM public.notification_device_deliveries d
     WHERE d.id = p_delivery_id
       AND d.claim_token = p_claim_token
       AND d.status = 'processing'
     FOR UPDATE;

    IF NOT FOUND THEN
        RETURN false;
    END IF;

    -- FCM accepted the old snapshot. If the device token changed
    -- while sending, queue one more delivery to the new token.
    IF p_success THEN
        SELECT t.fcm_token
          INTO v_current_token
          FROM public.user_fcm_tokens t
         WHERE t.id = v_delivery.device_id
           AND t.user_id = v_delivery.recipient_user_id
           AND t.is_active = true
           AND t.fcm_token IS NOT NULL
           AND t.fcm_token <> ''
         FOR UPDATE;

        IF v_current_token IS NOT NULL
           AND v_current_token IS DISTINCT FROM v_delivery.fcm_token
           AND v_delivery.attempts < 8
        THEN
            UPDATE public.notification_device_deliveries
               SET status = 'pending',
                   fcm_token = v_current_token,
                   last_error = 'Token rotated during delivery; retrying with current token',
                   locked_at = NULL,
                   claim_token = NULL,
                   processed_at = NULL,
                   next_attempt_at = now()
             WHERE id = p_delivery_id
               AND claim_token = p_claim_token;
        ELSE
            UPDATE public.notification_device_deliveries
               SET status = 'sent',
                   last_error = NULL,
                   locked_at = NULL,
                   claim_token = NULL,
                   processed_at = now(),
                   next_attempt_at = NULL
             WHERE id = p_delivery_id
               AND claim_token = p_claim_token;
        END IF;

        RETURN true;
    END IF;

    IF p_invalid_token THEN
        -- Exact device + exact token match prevents deactivating a
        -- token that was rotated after this attempt was claimed.
        UPDATE public.user_fcm_tokens
           SET is_active = false,
               updated_at = now()
         WHERE id = v_delivery.device_id
           AND user_id = v_delivery.recipient_user_id
           AND fcm_token = v_delivery.fcm_token;

        SELECT t.fcm_token
          INTO v_current_token
          FROM public.user_fcm_tokens t
         WHERE t.id = v_delivery.device_id
           AND t.user_id = v_delivery.recipient_user_id
           AND t.is_active = true
           AND t.fcm_token IS NOT NULL
           AND t.fcm_token <> ''
         FOR UPDATE;

        IF v_current_token IS NOT NULL
           AND v_current_token IS DISTINCT FROM v_delivery.fcm_token
           AND v_delivery.attempts < 8
        THEN
            UPDATE public.notification_device_deliveries
               SET status = 'pending',
                   fcm_token = v_current_token,
                   last_error = 'Token rotated during delivery; retrying with current token',
                   locked_at = NULL,
                   claim_token = NULL,
                   processed_at = NULL,
                   next_attempt_at = now()
             WHERE id = p_delivery_id
               AND claim_token = p_claim_token;
        ELSE
            UPDATE public.notification_device_deliveries
               SET status = 'failed',
                   last_error = COALESCE(p_error, 'FCM token is unregistered'),
                   locked_at = NULL,
                   claim_token = NULL,
                   processed_at = now(),
                   next_attempt_at = NULL
             WHERE id = p_delivery_id
               AND claim_token = p_claim_token;
        END IF;

        RETURN true;
    END IF;

    IF v_delivery.attempts >= 8 THEN
        UPDATE public.notification_device_deliveries
           SET status = 'failed',
               last_error = COALESCE(p_error, 'FCM delivery failed'),
               locked_at = NULL,
               claim_token = NULL,
               processed_at = now(),
               next_attempt_at = NULL
         WHERE id = p_delivery_id
           AND claim_token = p_claim_token;
    ELSE
        v_retry_seconds := LEAST(
            3600,
            (15 * power(2, LEAST(v_delivery.attempts - 1, 8)))::integer
        );

        UPDATE public.notification_device_deliveries
           SET status = 'pending',
               last_error = COALESCE(p_error, 'FCM delivery failed'),
               locked_at = NULL,
               claim_token = NULL,
               processed_at = NULL,
               next_attempt_at = now() + make_interval(secs => v_retry_seconds)
         WHERE id = p_delivery_id
           AND claim_token = p_claim_token;
    END IF;

    RETURN true;
END;
$function$;

REVOKE ALL ON FUNCTION
    public.complete_notification_device_delivery(uuid, uuid, boolean, boolean, text)
FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION
    public.complete_notification_device_delivery(uuid, uuid, boolean, boolean, text)
TO service_role;

-- =========================================================
-- Parent claim functions: claim token + 5-minute lease.
-- Explicit return signatures expose parent_claim_token.
-- =========================================================

DROP FUNCTION IF EXISTS public.claim_group_notifications(integer);
CREATE FUNCTION public.claim_group_notifications(p_batch_size integer DEFAULT 50)
RETURNS SETOF public.notification_outbox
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
        SELECT n.id
        FROM public.notification_outbox n
        WHERE (
            n.status = 'pending'
            AND (n.next_attempt_at IS NULL OR n.next_attempt_at <= now())
        ) OR (
            n.status = 'processing'
            AND (n.locked_at IS NULL OR n.locked_at < now() - interval '5 minutes')
        )
        ORDER BY n.created_at
        FOR UPDATE SKIP LOCKED
        LIMIT LEAST(GREATEST(COALESCE(p_batch_size, 4), 1), 20)
    )
    UPDATE public.notification_outbox n
       SET status = 'processing',
           attempts = n.attempts + 1,
           locked_at = now(),
           claim_token = gen_random_uuid(),
           last_error = NULL
      FROM picked p
     WHERE n.id = p.id
    RETURNING n.*;
END;
$function$;

DROP FUNCTION IF EXISTS public.claim_supplier_notifications(integer);
CREATE FUNCTION public.claim_supplier_notifications(p_batch_size integer DEFAULT 50)
RETURNS TABLE (
    id uuid,
    recipient_user_id uuid,
    title text,
    body text,
    data jsonb,
    attempts integer,
    parent_claim_token uuid
)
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
        SELECT n.id
        FROM public.supplier_notification_outbox n
        WHERE (
            n.status = 'pending'
            AND (n.next_attempt_at IS NULL OR n.next_attempt_at <= now())
        ) OR (
            n.status = 'processing'
            AND (n.locked_at IS NULL OR n.locked_at < now() - interval '5 minutes')
        )
        ORDER BY n.created_at
        FOR UPDATE SKIP LOCKED
        LIMIT LEAST(GREATEST(COALESCE(p_batch_size, 4), 1), 20)
    )
    UPDATE public.supplier_notification_outbox n
       SET status = 'processing',
           attempts = n.attempts + 1,
           locked_at = now(),
           claim_token = gen_random_uuid(),
           last_error = NULL
      FROM picked p
     WHERE n.id = p.id
    RETURNING n.id, n.recipient_user_id, n.title, n.body, n.data,
              n.attempts, n.claim_token;
END;
$function$;

DROP FUNCTION IF EXISTS public.claim_online_party_notifications(integer);
CREATE FUNCTION public.claim_online_party_notifications(p_batch_size integer DEFAULT 50)
RETURNS TABLE (
    id uuid,
    recipient_user_id uuid,
    title text,
    body text,
    data jsonb,
    attempts integer,
    parent_claim_token uuid
)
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
        SELECT n.id
        FROM public.online_party_notification_outbox n
        WHERE (
            n.status = 'pending'
            AND (n.next_attempt_at IS NULL OR n.next_attempt_at <= now())
        ) OR (
            n.status = 'processing'
            AND (n.locked_at IS NULL OR n.locked_at < now() - interval '5 minutes')
        )
        ORDER BY n.created_at
        FOR UPDATE SKIP LOCKED
        LIMIT LEAST(GREATEST(COALESCE(p_batch_size, 4), 1), 20)
    )
    UPDATE public.online_party_notification_outbox n
       SET status = 'processing',
           attempts = n.attempts + 1,
           locked_at = now(),
           claim_token = gen_random_uuid(),
           last_error = NULL
      FROM picked p
     WHERE n.id = p.id
    RETURNING n.id, n.recipient_user_id, n.title, n.body, n.data,
              n.attempts, n.claim_token;
END;
$function$;

DROP FUNCTION IF EXISTS public.claim_chat_notifications(integer);
CREATE FUNCTION public.claim_chat_notifications(p_batch_size integer DEFAULT 50)
RETURNS TABLE (
    id uuid,
    recipient_user_id uuid,
    title text,
    body text,
    data jsonb,
    attempts integer,
    parent_claim_token uuid
)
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
        SELECT n.id
        FROM public.chat_notification_outbox n
        WHERE (
            n.status = 'pending'
            AND (n.next_attempt_at IS NULL OR n.next_attempt_at <= now())
        ) OR (
            n.status = 'processing'
            AND (n.locked_at IS NULL OR n.locked_at < now() - interval '5 minutes')
        )
        ORDER BY n.created_at
        FOR UPDATE SKIP LOCKED
        LIMIT LEAST(GREATEST(COALESCE(p_batch_size, 4), 1), 20)
    )
    UPDATE public.chat_notification_outbox n
       SET status = 'processing',
           attempts = n.attempts + 1,
           locked_at = now(),
           claim_token = gen_random_uuid(),
           last_error = NULL
      FROM picked p
     WHERE n.id = p.id
    RETURNING n.id, n.recipient_user_id, n.title, n.body, n.data,
              n.attempts, n.claim_token;
END;
$function$;

DROP FUNCTION IF EXISTS public.claim_property_notifications(integer);
CREATE FUNCTION public.claim_property_notifications(p_batch_size integer DEFAULT 50)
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
        SELECT n.id
        FROM public.property_notification_outbox n
        WHERE (
            n.status = 'pending'
            AND (n.next_attempt_at IS NULL OR n.next_attempt_at <= now())
        ) OR (
            n.status = 'processing'
            AND (n.locked_at IS NULL OR n.locked_at < now() - interval '5 minutes')
        )
        ORDER BY n.created_at
        FOR UPDATE SKIP LOCKED
        LIMIT LEAST(GREATEST(COALESCE(p_batch_size, 4), 1), 20)
    )
    UPDATE public.property_notification_outbox n
       SET status = 'processing',
           attempts = n.attempts + 1,
           locked_at = now(),
           claim_token = gen_random_uuid(),
           last_error = NULL
      FROM picked p
     WHERE n.id = p.id
    RETURNING n.*;
END;
$function$;

DROP FUNCTION IF EXISTS public.claim_service_notifications(integer);
CREATE FUNCTION public.claim_service_notifications(p_batch_size integer DEFAULT 50)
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
        SELECT n.id
        FROM public.service_notification_outbox n
        WHERE (
            n.status = 'pending'
            AND (n.next_attempt_at IS NULL OR n.next_attempt_at <= now())
        ) OR (
            n.status = 'processing'
            AND (n.locked_at IS NULL OR n.locked_at < now() - interval '5 minutes')
        )
        ORDER BY n.created_at
        FOR UPDATE SKIP LOCKED
        LIMIT LEAST(GREATEST(COALESCE(p_batch_size, 4), 1), 20)
    )
    UPDATE public.service_notification_outbox n
       SET status = 'processing',
           attempts = n.attempts + 1,
           locked_at = now(),
           claim_token = gen_random_uuid(),
           last_error = NULL
      FROM picked p
     WHERE n.id = p.id
    RETURNING n.*;
END;
$function$;

-- =========================================================
-- Parent lease renewal.
-- =========================================================

CREATE OR REPLACE FUNCTION public.renew_notification_parent_claim(
    p_source_table text,
    p_event_id uuid,
    p_claim_token uuid
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_renewed boolean := false;
BEGIN
    IF COALESCE(auth.role(), '') <> 'service_role' THEN
        RAISE EXCEPTION 'Service role required';
    END IF;

    IF p_source_table NOT IN (
        'notification_outbox',
        'supplier_notification_outbox',
        'online_party_notification_outbox',
        'chat_notification_outbox',
        'property_notification_outbox',
        'service_notification_outbox'
    ) THEN
        RAISE EXCEPTION 'Invalid notification source';
    END IF;

    EXECUTE format(
        'UPDATE public.%I SET locked_at = now() ' ||
        'WHERE id = $1 AND claim_token = $2 AND status = ''processing'' ' ||
        'RETURNING true',
        p_source_table
    )
    INTO v_renewed
    USING p_event_id, p_claim_token;

    RETURN COALESCE(v_renewed, false);
END;
$function$;

-- =========================================================
-- Atomic parent finalization with partial-success semantics:
-- at least one sent + no unfinished deliveries => sent.
-- =========================================================

CREATE OR REPLACE FUNCTION public.finalize_notification_parent(
    p_source_table text,
    p_event_id uuid,
    p_claim_token uuid
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_attempts integer;
    v_total integer;
    v_sent integer;
    v_failed integer;
    v_unfinished integer;
    v_pending integer;
    v_processing integer;
    v_next_attempt timestamptz;
    v_status text;
    v_error text;
    v_processed_at timestamptz;
    v_updated integer;
    v_backoff integer;
BEGIN
    IF COALESCE(auth.role(), '') <> 'service_role' THEN
        RAISE EXCEPTION 'Service role required';
    END IF;

    IF p_source_table NOT IN (
        'notification_outbox',
        'supplier_notification_outbox',
        'online_party_notification_outbox',
        'chat_notification_outbox',
        'property_notification_outbox',
        'service_notification_outbox'
    ) THEN
        RAISE EXCEPTION 'Invalid notification source';
    END IF;

    EXECUTE format(
        'SELECT attempts FROM public.%I ' ||
        'WHERE id = $1 AND claim_token = $2 AND status = ''processing'' ' ||
        'FOR UPDATE',
        p_source_table
    )
    INTO v_attempts
    USING p_event_id, p_claim_token;

    IF v_attempts IS NULL THEN
        RETURN jsonb_build_object('updated', false, 'reason', 'parent_claim_lost');
    END IF;

    SELECT
        count(*)::integer,
        count(*) FILTER (WHERE d.status = 'sent')::integer,
        count(*) FILTER (WHERE d.status = 'failed')::integer,
        count(*) FILTER (WHERE d.status IN ('pending', 'processing'))::integer,
        count(*) FILTER (WHERE d.status = 'pending')::integer,
        count(*) FILTER (WHERE d.status = 'processing')::integer,
        min(d.next_attempt_at) FILTER (WHERE d.status = 'pending')
    INTO
        v_total, v_sent, v_failed, v_unfinished,
        v_pending, v_processing, v_next_attempt
    FROM public.notification_device_deliveries d
    WHERE d.source_table = p_source_table
      AND d.event_id = p_event_id;

    v_sent := COALESCE(v_sent, 0);
    v_failed := COALESCE(v_failed, 0);
    v_unfinished := COALESCE(v_unfinished, 0);
    v_pending := COALESCE(v_pending, 0);
    v_processing := COALESCE(v_processing, 0);
    v_total := COALESCE(v_total, 0);

    IF v_total = 0 THEN
        IF v_attempts >= 8 THEN
            v_status := 'failed';
            v_error := 'No active FCM device tokens found after maximum parent attempts';
            v_processed_at := now();
            v_next_attempt := NULL;
        ELSE
            v_status := 'pending';
            v_error := 'No active FCM device tokens found';
            v_backoff := LEAST(3600, (15 * power(2, LEAST(v_attempts - 1, 8)))::integer);
            v_next_attempt := now() + make_interval(secs => v_backoff);
            v_processed_at := NULL;
        END IF;
    ELSIF v_unfinished > 0 THEN
        v_status := 'pending';
        v_error := format(
            'Device deliveries pending=%s processing=%s failed=%s sent=%s',
            v_pending, v_processing, v_failed, v_sent
        );
        SELECT min(
            CASE
                WHEN d.status = 'pending' THEN
                    CASE
                        WHEN d.next_attempt_at IS NULL
                          OR d.next_attempt_at <= now()
                        THEN now() + interval '1 minute'
                        ELSE d.next_attempt_at
                    END
                ELSE COALESCE(
                    d.locked_at + interval '5 minutes',
                    now() + interval '1 minute'
                )
            END
        )
        INTO v_next_attempt
        FROM public.notification_device_deliveries d
        WHERE d.source_table = p_source_table
          AND d.event_id = p_event_id
          AND d.status IN ('pending', 'processing');

        v_next_attempt := COALESCE(v_next_attempt, now() + interval '1 minute');
        v_processed_at := NULL;
    ELSIF v_sent > 0 THEN
        v_status := 'sent';
        v_error := CASE
            WHEN v_failed > 0 THEN format(
                'Partial delivery: sent=%s failed=%s; failed device details remain in notification_device_deliveries',
                v_sent, v_failed
            )
            ELSE NULL
        END;
        v_processed_at := now();
        v_next_attempt := NULL;
    ELSE
        v_status := 'failed';
        v_error := format(
            'All %s device delivery(s) failed; details remain in notification_device_deliveries',
            v_failed
        );
        v_processed_at := now();
        v_next_attempt := NULL;
    END IF;

    EXECUTE format(
        'UPDATE public.%I ' ||
        'SET status = $3, last_error = $4, processed_at = $5, ' ||
        'next_attempt_at = $6, locked_at = NULL, claim_token = NULL ' ||
        'WHERE id = $1 AND claim_token = $2 AND status = ''processing''',
        p_source_table
    )
    USING p_event_id, p_claim_token, v_status, v_error, v_processed_at, v_next_attempt;

    GET DIAGNOSTICS v_updated = ROW_COUNT;

    RETURN jsonb_build_object(
        'updated', v_updated = 1,
        'status', v_status,
        'sent', v_sent,
        'failed', v_failed,
        'unfinished', v_unfinished,
        'last_error', v_error
    );
END;
$function$;

-- Lock down all claim / lifecycle RPCs to service_role.
REVOKE ALL ON FUNCTION public.claim_group_notifications(integer)
FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.claim_supplier_notifications(integer)
FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.claim_online_party_notifications(integer)
FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.claim_chat_notifications(integer)
FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.claim_property_notifications(integer)
FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.claim_service_notifications(integer)
FROM PUBLIC, anon, authenticated;

GRANT EXECUTE ON FUNCTION public.claim_group_notifications(integer) TO service_role;
GRANT EXECUTE ON FUNCTION public.claim_supplier_notifications(integer) TO service_role;
GRANT EXECUTE ON FUNCTION public.claim_online_party_notifications(integer) TO service_role;
GRANT EXECUTE ON FUNCTION public.claim_chat_notifications(integer) TO service_role;
GRANT EXECUTE ON FUNCTION public.claim_property_notifications(integer) TO service_role;
GRANT EXECUTE ON FUNCTION public.claim_service_notifications(integer) TO service_role;

REVOKE ALL ON FUNCTION
    public.renew_notification_parent_claim(text, uuid, uuid)
FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION
    public.renew_notification_parent_claim(text, uuid, uuid)
TO service_role;

REVOKE ALL ON FUNCTION
    public.finalize_notification_parent(text, uuid, uuid)
FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION
    public.finalize_notification_parent(text, uuid, uuid)
TO service_role;

COMMIT;

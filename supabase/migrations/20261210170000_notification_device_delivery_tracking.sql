BEGIN;

-- =========================================================
-- Per-device delivery tracking for all six notification queues
-- =========================================================

CREATE TABLE IF NOT EXISTS public.notification_device_deliveries (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),

    source_table text NOT NULL CHECK (
        source_table IN (
            'notification_outbox',
            'supplier_notification_outbox',
            'online_party_notification_outbox',
            'chat_notification_outbox',
            'property_notification_outbox',
            'service_notification_outbox'
        )
    ),

    event_id uuid NOT NULL,
    recipient_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,

    -- Deliberately no FK to user_fcm_tokens:
    -- delivery history must survive token deletion/rotation.
    device_id uuid NOT NULL,

    status text NOT NULL DEFAULT 'pending'
        CHECK (status IN ('pending', 'processing', 'sent', 'failed')),

    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    last_error text,

    created_at timestamptz NOT NULL DEFAULT now(),
    locked_at timestamptz,
    processed_at timestamptz,

    UNIQUE (source_table, event_id, device_id)
);

ALTER TABLE public.notification_device_deliveries
    ADD COLUMN IF NOT EXISTS claim_token uuid;

CREATE INDEX IF NOT EXISTS notification_device_deliveries_claim_idx
ON public.notification_device_deliveries
    (source_table, event_id, status, created_at);

CREATE INDEX IF NOT EXISTS notification_device_deliveries_stale_idx
ON public.notification_device_deliveries (locked_at)
WHERE status = 'processing';

ALTER TABLE public.notification_device_deliveries ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON public.notification_device_deliveries
FROM PUBLIC, anon, authenticated;

GRANT ALL ON public.notification_device_deliveries TO service_role;


-- =========================================================
-- Seed active devices for one outbox event.
-- Idempotent: an existing device/event pair is never reset.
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

    INSERT INTO public.notification_device_deliveries (
        source_table,
        event_id,
        recipient_user_id,
        device_id
    )
    SELECT
        p_source_table,
        p_event_id,
        p_recipient_user_id,
        t.id
    FROM public.user_fcm_tokens t
    WHERE t.user_id = p_recipient_user_id
      AND t.is_active = true
    ON CONFLICT (source_table, event_id, device_id) DO NOTHING;

    GET DIAGNOSTICS v_inserted = ROW_COUNT;
    RETURN v_inserted;
END;
$function$;

REVOKE ALL ON FUNCTION public.seed_notification_device_deliveries(text, uuid, uuid)
FROM PUBLIC, anon, authenticated;

GRANT EXECUTE ON FUNCTION public.seed_notification_device_deliveries(text, uuid, uuid)
TO service_role;


-- =========================================================
-- Atomically claim device deliveries.
-- Missing/inactive tokens are marked failed instead of
-- remaining pending forever.
-- =========================================================

DROP FUNCTION IF EXISTS public.claim_notification_device_deliveries(text, uuid, integer);

CREATE OR REPLACE FUNCTION public.claim_notification_device_deliveries(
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

    -- A deleted or inactive device cannot receive this delivery.
    UPDATE public.notification_device_deliveries d
       SET status = 'failed',
           last_error = 'FCM device token is no longer active',
           processed_at = now(),
           locked_at = NULL,
           claim_token = NULL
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
       );

    -- A worker may crash during the eighth attempt.
    -- Do not leave such stale processing rows stuck forever.
    UPDATE public.notification_device_deliveries d
       SET status = 'failed',
           last_error = COALESCE(
               d.last_error,
               'Maximum delivery attempts reached after worker interruption'
           ),
           locked_at = NULL,
           processed_at = now(),
           claim_token = NULL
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
        SELECT d.id
        FROM public.notification_device_deliveries d
        JOIN public.user_fcm_tokens t
          ON t.id = d.device_id
         AND t.user_id = d.recipient_user_id
         AND t.is_active = true
        WHERE d.source_table = p_source_table
          AND d.event_id = p_event_id
          AND (
              d.status = 'pending'
              OR (
                  d.status = 'processing'
                  AND (
                      d.locked_at IS NULL
                      OR d.locked_at < now() - interval '5 minutes'
                  )
              )
          )
          AND d.attempts < 8
        ORDER BY d.created_at
        FOR UPDATE OF d SKIP LOCKED
        LIMIT LEAST(GREATEST(COALESCE(p_batch_size, 200), 1), 500)
    )
    UPDATE public.notification_device_deliveries d
       SET status = 'processing',
           attempts = d.attempts + 1,
           locked_at = now(),
           claim_token = gen_random_uuid(),
           last_error = NULL
      FROM picked p
     WHERE d.id = p.id
    RETURNING
        d.id,
        d.device_id,
        (
            SELECT t.fcm_token
            FROM public.user_fcm_tokens t
            WHERE t.id = d.device_id
        ),
        d.attempts,
        d.claim_token;
END;
$function$;

REVOKE ALL ON FUNCTION public.claim_notification_device_deliveries(text, uuid, integer)
FROM PUBLIC, anon, authenticated;

GRANT EXECUTE ON FUNCTION public.claim_notification_device_deliveries(text, uuid, integer)
TO service_role;


-- Renew a device-delivery lease only while the caller still owns it.
CREATE OR REPLACE FUNCTION public.renew_notification_device_delivery_claim(
    p_delivery_id uuid,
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

    UPDATE public.notification_device_deliveries
       SET locked_at = now()
     WHERE id = p_delivery_id
       AND claim_token = p_claim_token
       AND status = 'processing'
    RETURNING true INTO v_renewed;

    RETURN COALESCE(v_renewed, false);
END;
$function$;

REVOKE ALL ON FUNCTION
    public.renew_notification_device_delivery_claim(uuid, uuid)
FROM PUBLIC, anon, authenticated;

GRANT EXECUTE ON FUNCTION
    public.renew_notification_device_delivery_claim(uuid, uuid)
TO service_role;

COMMIT;

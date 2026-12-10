-- Align Ledger: notification device claim snapshot + parent finalization reconciliation
-- Apply first to local database alignledger_push_test.
-- This migration preserves multiple active devices per user.

BEGIN;

-- 1) Claim the active device row and persist the exact FCM token snapshot
--    used by the worker. complete_notification_device_delivery() compares
--    this snapshot with the current token to detect token rotation safely.
CREATE OR REPLACE FUNCTION public.claim_notification_device_deliveries(
    p_source_table text,
    p_event_id uuid,
    p_batch_size integer DEFAULT 200
)
RETURNS TABLE(
    delivery_id uuid,
    device_id uuid,
    fcm_token text,
    attempts integer,
    claim_token uuid
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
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

    -- Fail pending or expired processing deliveries whose device is no
    -- longer active. A fresh active device is seeded during parent finalize.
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
       );

    -- Recover a worker crash on the final permitted attempt.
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
        SELECT d.id, t.fcm_token
        FROM public.notification_device_deliveries d
        JOIN public.user_fcm_tokens t
          ON t.id = d.device_id
         AND t.user_id = d.recipient_user_id
         AND t.is_active = true
         AND t.fcm_token IS NOT NULL
         AND t.fcm_token <> ''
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
           fcm_token = p.fcm_token,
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

-- 2) Reconcile currently active devices immediately before aggregating
--    delivery states. This catches a newly registered device whose token
--    received a new user_fcm_tokens.id while the parent event was processing.
CREATE OR REPLACE FUNCTION public.finalize_notification_parent(
    p_source_table text,
    p_event_id uuid,
    p_claim_token uuid
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
    v_attempts integer;
    v_recipient uuid;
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

    -- Lock and validate the parent claim; fetch recipient in the same query.
    EXECUTE format(
        'SELECT attempts, recipient_user_id FROM public.%I ' ||
        'WHERE id = $1 AND claim_token = $2 AND status = ''processing'' ' ||
        'FOR UPDATE',
        p_source_table
    )
    INTO v_attempts, v_recipient
    USING p_event_id, p_claim_token;

    IF v_attempts IS NULL OR v_recipient IS NULL THEN
        RETURN jsonb_build_object(
            'updated', false,
            'reason', 'parent_claim_lost'
        );
    END IF;

    -- Add any currently active device not already represented for this event.
    -- This supports multiple devices and token rotation that creates a new row ID.
    INSERT INTO public.notification_device_deliveries (
        source_table,
        event_id,
        recipient_user_id,
        device_id,
        status,
        attempts,
        created_at
    )
    SELECT
        p_source_table,
        p_event_id,
        v_recipient,
        t.id,
        'pending',
        0,
        now()
    FROM public.user_fcm_tokens t
    WHERE t.user_id = v_recipient
      AND t.is_active = true
      AND t.fcm_token IS NOT NULL
      AND t.fcm_token <> ''
    ON CONFLICT (source_table, event_id, device_id) DO NOTHING;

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
            v_backoff := LEAST(
                3600,
                (15 * power(2, LEAST(v_attempts - 1, 8)))::integer
            );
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

        v_next_attempt := COALESCE(
            v_next_attempt,
            now() + interval '1 minute'
        );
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
    USING
        p_event_id,
        p_claim_token,
        v_status,
        v_error,
        v_processed_at,
        v_next_attempt;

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

REVOKE ALL ON FUNCTION
    public.claim_notification_device_deliveries(text, uuid, integer)
FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION
    public.claim_notification_device_deliveries(text, uuid, integer)
TO service_role;

REVOKE ALL ON FUNCTION
    public.finalize_notification_parent(text, uuid, uuid)
FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION
    public.finalize_notification_parent(text, uuid, uuid)
TO service_role;

COMMIT;

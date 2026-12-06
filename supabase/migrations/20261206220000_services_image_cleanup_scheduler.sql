BEGIN;

-- Schedule the Storage cleanup worker every five minutes.
-- A dedicated Vault secret must exist before this migration is applied.

DO $block$
DECLARE
    v_secret_count integer;
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_extension WHERE extname = 'pg_cron'
    ) OR NOT EXISTS (
        SELECT 1 FROM pg_extension WHERE extname = 'pg_net'
    ) OR NOT EXISTS (
        SELECT 1 FROM pg_extension WHERE extname = 'supabase_vault'
    ) THEN
        RAISE EXCEPTION 'Required extensions pg_cron, pg_net and supabase_vault are not available';
    END IF;

    SELECT count(*)
    INTO v_secret_count
    FROM vault.decrypted_secrets
    WHERE name = 'service_cleanup_worker_secret';

    IF v_secret_count <> 1 THEN
        RAISE EXCEPTION 'Create exactly one Vault secret named service_cleanup_worker_secret before applying this migration';
    END IF;

    -- Replace only this worker's job; preserve all existing Cron jobs.
    PERFORM cron.unschedule(jobid)
    FROM cron.job
    WHERE jobname = 'service-images-cleanup-every-five-minutes';

    PERFORM cron.schedule(
        'service-images-cleanup-every-five-minutes',
        '*/5 * * * *',
        $command$
            SELECT net.http_post(
                url := 'https://tcfplmljllqapezliskb.supabase.co/functions/v1/service-images-cleanup',
                headers := jsonb_build_object(
                    'Content-Type', 'application/json',
                    'x-cleanup-secret',
                    (
                        SELECT decrypted_secret
                        FROM vault.decrypted_secrets
                        WHERE name = 'service_cleanup_worker_secret'
                        LIMIT 1
                    )
                ),
                body := '{"limit":20}'::jsonb,
                timeout_milliseconds := 55000
            );
        $command$
    );
END;
$block$;

COMMIT;

-- Expose the database clock to authenticated chat clients for accurate timer display.
-- Client-side countdowns use this timestamp to correct local device clock skew.

BEGIN;

CREATE OR REPLACE FUNCTION public.chat_get_server_time()
RETURNS timestamptz
LANGUAGE sql
VOLATILE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
  SELECT clock_timestamp();
$$;

REVOKE ALL ON FUNCTION public.chat_get_server_time() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.chat_get_server_time() TO authenticated;

COMMIT;

-- Deactivate only the current authenticated user's exact FCM token.
-- Other devices registered to the same account remain active.
BEGIN;

CREATE OR REPLACE FUNCTION public.deactivate_my_fcm_token(p_token text)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
    v_user uuid := (SELECT auth.uid());
    v_updated integer;
BEGIN
    IF v_user IS NULL THEN
        RAISE EXCEPTION 'Authentication required.';
    END IF;

    IF p_token IS NULL OR length(trim(p_token)) = 0 THEN
        RAISE EXCEPTION 'Invalid FCM token.';
    END IF;

    UPDATE public.user_fcm_tokens
       SET is_active = false,
           updated_at = now()
     WHERE user_id = v_user
       AND fcm_token = trim(p_token)
       AND is_active = true;

    GET DIAGNOSTICS v_updated = ROW_COUNT;
    RETURN v_updated > 0;
END;
$function$;

REVOKE ALL ON FUNCTION public.deactivate_my_fcm_token(text)
FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.deactivate_my_fcm_token(text)
TO authenticated;

COMMIT;

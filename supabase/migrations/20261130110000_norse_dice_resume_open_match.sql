BEGIN;

-- Return the authenticated user's latest unfinished Norse Dice match/room.
-- Expired records are first marked expired so they no longer block new matches.
CREATE OR REPLACE FUNCTION public.norse_dice_get_my_open_match()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
    v_uid uuid := auth.uid();
    v_match_id uuid;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    UPDATE public.norse_dice_matches
    SET status = 'expired', updated_at = now()
    WHERE status IN ('waiting', 'active')
      AND expires_at <= now()
      AND (player_one_id = v_uid OR player_two_id = v_uid);

    SELECT m.id
    INTO v_match_id
    FROM public.norse_dice_matches AS m
    WHERE m.status IN ('waiting', 'active')
      AND m.expires_at > now()
      AND (m.player_one_id = v_uid OR m.player_two_id = v_uid)
    ORDER BY
      CASE WHEN m.status = 'active' THEN 0 ELSE 1 END,
      m.updated_at DESC,
      m.created_at DESC
    LIMIT 1;

    IF v_match_id IS NULL THEN
        RETURN jsonb_build_object('found', false, 'match', NULL);
    END IF;

    RETURN jsonb_build_object(
        'found', true,
        'match', public.norse_dice_snapshot(v_match_id)
    );
END;
$function$;

REVOKE ALL ON FUNCTION public.norse_dice_get_my_open_match() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.norse_dice_get_my_open_match() TO authenticated, service_role;

COMMIT;

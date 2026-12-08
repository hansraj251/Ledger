BEGIN;

-- Let either participant explicitly close a waiting or active match.
-- This releases the user's active-match guard used by random matchmaking.
CREATE OR REPLACE FUNCTION public.arrow_maze_leave_match(p_match_id uuid)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
    v_uid uuid := auth.uid();
BEGIN
    IF v_uid IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;

    UPDATE public.arrow_maze_matches
    SET status = 'cancelled', updated_at = now(), expires_at = now()
    WHERE id = p_match_id
      AND status IN ('waiting', 'active')
      AND (player_one_id = v_uid OR player_two_id = v_uid);

    IF NOT FOUND THEN
        -- A completed/expired/cancelled match is already closed.
        IF NOT EXISTS (
            SELECT 1 FROM public.arrow_maze_matches
            WHERE id = p_match_id
              AND (player_one_id = v_uid OR player_two_id = v_uid)
        ) THEN
            RAISE EXCEPTION 'Match not found or you are not a participant';
        END IF;
    END IF;
END;
$function$;

REVOKE ALL ON FUNCTION public.arrow_maze_leave_match(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.arrow_maze_leave_match(uuid) TO authenticated;

COMMIT;

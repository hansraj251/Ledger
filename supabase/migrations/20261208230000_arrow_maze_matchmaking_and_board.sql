BEGIN;

-- Keep invite-code rooms separate from the public random-match queue.
ALTER TABLE public.arrow_maze_matches
    ADD COLUMN IF NOT EXISTS match_type text NOT NULL DEFAULT 'private';

DO $constraint$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'arrow_maze_matches_match_type_check'
          AND conrelid = 'public.arrow_maze_matches'::regclass
    ) THEN
        ALTER TABLE public.arrow_maze_matches
            ADD CONSTRAINT arrow_maze_matches_match_type_check
            CHECK (match_type IN ('private', 'random'));
    END IF;
END;
$constraint$;

CREATE INDEX IF NOT EXISTS arrow_maze_random_waiting_idx
    ON public.arrow_maze_matches (created_at, updated_at)
    WHERE status = 'waiting' AND match_type = 'random';

-- Generate a full 10x7 board with all four directions represented.
-- The board is constructed in a valid removal order: each selected arrow
-- has a completely clear ray to an outer edge at the time it is selected.
CREATE OR REPLACE FUNCTION public.arrow_maze_make_board()
RETURNS jsonb
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path TO 'public', 'auth'
AS $function$
DECLARE
    v_board jsonb := '[]'::jsonb;
    v_remaining boolean[] := array_fill(true, ARRAY[70]);
    v_cells integer[];
    v_dirs text[];
    v_cell integer;
    v_row integer;
    v_col integer;
    v_pick integer;
    v_dir text;
    v_dr integer;
    v_dc integer;
    v_r integer;
    v_c integer;
    v_clear boolean;
    v_total integer := 70;
    v_directions text[] := ARRAY['UP', 'DOWN', 'LEFT', 'RIGHT'];
    i integer;
BEGIN
    -- Seed one guaranteed clear arrow from each side so every direction appears.
    v_board := v_board || jsonb_build_array(jsonb_build_object('id', 4,  'row', 0, 'column', 3, 'direction', 'UP'));
    v_remaining[4] := false; v_total := v_total - 1;
    v_board := v_board || jsonb_build_array(jsonb_build_object('id', 67, 'row', 9, 'column', 3, 'direction', 'DOWN'));
    v_remaining[67] := false; v_total := v_total - 1;
    v_board := v_board || jsonb_build_array(jsonb_build_object('id', 36, 'row', 5, 'column', 0, 'direction', 'LEFT'));
    v_remaining[36] := false; v_total := v_total - 1;
    v_board := v_board || jsonb_build_array(jsonb_build_object('id', 42, 'row', 5, 'column', 6, 'direction', 'RIGHT'));
    v_remaining[42] := false; v_total := v_total - 1;

    WHILE v_total > 0 LOOP
        v_cells := ARRAY[]::integer[];
        v_dirs := ARRAY[]::text[];

        FOR v_cell IN 1..70 LOOP
            IF NOT v_remaining[v_cell] THEN CONTINUE; END IF;
            v_row := (v_cell - 1) / 7;
            v_col := (v_cell - 1) % 7;

            FOREACH v_dir IN ARRAY v_directions LOOP
                v_dr := CASE v_dir WHEN 'UP' THEN -1 WHEN 'DOWN' THEN 1 ELSE 0 END;
                v_dc := CASE v_dir WHEN 'LEFT' THEN -1 WHEN 'RIGHT' THEN 1 ELSE 0 END;
                v_r := v_row + v_dr;
                v_c := v_col + v_dc;
                v_clear := true;
                WHILE v_r BETWEEN 0 AND 9 AND v_c BETWEEN 0 AND 6 LOOP
                    IF v_remaining[v_r * 7 + v_c + 1] THEN
                        v_clear := false;
                        EXIT;
                    END IF;
                    v_r := v_r + v_dr;
                    v_c := v_c + v_dc;
                END LOOP;
                IF v_clear THEN
                    v_cells := array_append(v_cells, v_cell);
                    v_dirs := array_append(v_dirs, v_dir);
                END IF;
            END LOOP;
        END LOOP;

        IF coalesce(array_length(v_cells, 1), 0) = 0 THEN
            RAISE EXCEPTION 'Arrow Maze board generator could not find a solvable move';
        END IF;

        v_pick := 1 + floor(random() * array_length(v_cells, 1))::integer;
        v_cell := v_cells[v_pick];
        v_dir := v_dirs[v_pick];
        v_row := (v_cell - 1) / 7;
        v_col := (v_cell - 1) % 7;

        v_board := v_board || jsonb_build_array(jsonb_build_object(
            'id', v_cell, 'row', v_row, 'column', v_col, 'direction', v_dir
        ));
        v_remaining[v_cell] := false;
        v_total := v_total - 1;
    END LOOP;

    RETURN v_board;
END;
$function$;

-- Add match type to participant-only snapshots.
CREATE OR REPLACE FUNCTION public.arrow_maze_snapshot(p_match_id uuid)
RETURNS jsonb
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path TO 'public', 'auth'
AS $function$
    SELECT jsonb_build_object(
        'id', m.id,
        'invite_code', m.invite_code,
        'match_type', m.match_type,
        'status', m.status,
        'player_one_id', m.player_one_id,
        'player_two_id', m.player_two_id,
        'my_player_id', auth.uid(),
        'board', m.board,
        'player_one_score', m.player_one_score,
        'player_two_score', m.player_two_score,
        'player_one_cleared', m.player_one_cleared,
        'player_two_cleared', m.player_two_cleared,
        'player_one_blocked', m.player_one_blocked,
        'player_two_blocked', m.player_two_blocked,
        'winner_id', m.winner_id,
        'updated_at', m.updated_at
    )
    FROM public.arrow_maze_matches m
    WHERE m.id = p_match_id
      AND (m.player_one_id = auth.uid() OR m.player_two_id = auth.uid());
$function$;

-- Use UUID-derived codes, avoiding dependence on pgcrypto search_path.
CREATE OR REPLACE FUNCTION public.arrow_maze_create_room()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'auth'
AS $function$
DECLARE
    v_id uuid;
    v_code text;
BEGIN
    IF auth.uid() IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;
    LOOP
        v_code := upper(substr(replace(gen_random_uuid()::text, '-', ''), 1, 6));
        EXIT WHEN NOT EXISTS (SELECT 1 FROM public.arrow_maze_matches WHERE invite_code = v_code);
    END LOOP;
    INSERT INTO public.arrow_maze_matches(invite_code, player_one_id, board, match_type)
    VALUES (v_code, auth.uid(), public.arrow_maze_make_board(), 'private')
    RETURNING id INTO v_id;
    RETURN public.arrow_maze_snapshot(v_id);
END;
$function$;

-- Private room joining must never consume a random queue entry.
CREATE OR REPLACE FUNCTION public.arrow_maze_join_room(p_code text)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'auth'
AS $function$
DECLARE v_id uuid;
BEGIN
    IF auth.uid() IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;
    SELECT id INTO v_id
    FROM public.arrow_maze_matches
    WHERE invite_code = upper(trim(p_code))
      AND match_type = 'private'
      AND status = 'waiting'
      AND expires_at > now()
    FOR UPDATE;
    IF v_id IS NULL THEN RAISE EXCEPTION 'Room not found or no longer available'; END IF;
    UPDATE public.arrow_maze_matches
    SET player_two_id = auth.uid(), status = 'active', updated_at = now(), expires_at = now() + interval '2 hours'
    WHERE id = v_id AND player_one_id <> auth.uid() AND player_two_id IS NULL;
    IF NOT FOUND THEN RAISE EXCEPTION 'This room cannot be joined'; END IF;
    RETURN public.arrow_maze_snapshot(v_id);
END;
$function$;

-- Atomic matchmaking: the advisory transaction lock prevents two callers
-- from claiming the same waiting match or creating parallel queues.
CREATE OR REPLACE FUNCTION public.arrow_maze_random_match()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
    v_uid uuid := auth.uid();
    v_match public.arrow_maze_matches%rowtype;
    v_match_id uuid;
    v_code text;
BEGIN
    IF v_uid IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;
    PERFORM pg_advisory_xact_lock(91423, 1);

    UPDATE public.arrow_maze_matches
    SET status = 'expired', updated_at = now()
    WHERE status IN ('waiting', 'active') AND expires_at <= now();

    IF EXISTS (
        SELECT 1 FROM public.arrow_maze_matches
        WHERE status IN ('waiting', 'active')
          AND (player_one_id = v_uid OR player_two_id = v_uid)
    ) THEN
        RAISE EXCEPTION 'You already have an open or active Arrow Maze match';
    END IF;

    SELECT * INTO v_match
    FROM public.arrow_maze_matches
    WHERE match_type = 'random'
      AND status = 'waiting'
      AND expires_at > now()
      AND player_one_id <> v_uid
      AND player_two_id IS NULL
    ORDER BY created_at ASC
    LIMIT 1
    FOR UPDATE;

    IF FOUND THEN
        UPDATE public.arrow_maze_matches
        SET player_two_id = v_uid, status = 'active',
            expires_at = now() + interval '2 hours', updated_at = now()
        WHERE id = v_match.id;
        RETURN public.arrow_maze_snapshot(v_match.id);
    END IF;

    LOOP
        v_code := upper(substr(replace(gen_random_uuid()::text, '-', ''), 1, 6));
        EXIT WHEN NOT EXISTS (SELECT 1 FROM public.arrow_maze_matches WHERE invite_code = v_code);
    END LOOP;

    INSERT INTO public.arrow_maze_matches(player_one_id, player_two_id, invite_code, board, match_type, status, expires_at)
    VALUES (v_uid, NULL, v_code, public.arrow_maze_make_board(), 'random', 'waiting', now() + interval '5 minutes')
    RETURNING id INTO v_match_id;

    RETURN public.arrow_maze_snapshot(v_match_id);
END;
$function$;

CREATE OR REPLACE FUNCTION public.arrow_maze_cancel_random_search(p_match_id uuid)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE v_uid uuid := auth.uid();
BEGIN
    IF v_uid IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;
    PERFORM pg_advisory_xact_lock(91423, 1);
    UPDATE public.arrow_maze_matches
    SET status = 'cancelled', updated_at = now()
    WHERE id = p_match_id
      AND match_type = 'random'
      AND status = 'waiting'
      AND player_one_id = v_uid
      AND player_two_id IS NULL;
    IF NOT FOUND THEN RAISE EXCEPTION 'Search is no longer waiting or cannot be cancelled'; END IF;
END;
$function$;

REVOKE ALL ON FUNCTION public.arrow_maze_random_match() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.arrow_maze_cancel_random_search(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.arrow_maze_random_match() TO authenticated;
GRANT EXECUTE ON FUNCTION public.arrow_maze_cancel_random_search(uuid) TO authenticated;

COMMIT;

-- Unify online game leaderboard names with Chat > Profile.
-- Names are read directly from auth.users metadata for every player.
-- No separate Play/TicTacToe profile is required.
-- Existing stats, submissions, matches and ranking rules are preserved.

BEGIN;

-- ---------------------------------------------------------------------------
-- TicTacToe leaderboard
-- Preserve the existing ranking and response JSON shape.
-- Include every user with a stats row, even if no legacy TTT profile exists.
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.ttt_get_leaderboard()
RETURNS jsonb
LANGUAGE sql
SECURITY DEFINER
SET search_path = public, auth
AS $$
    SELECT COALESCE(
        jsonb_agg(
            jsonb_build_object(
                'rank', ranked.rank,
                'user_id', ranked.user_id,
                'display_name', ranked.display_name,
                'score', ranked.score,
                'wins', ranked.wins,
                'losses', ranked.losses,
                'draws', ranked.draws,
                'matches', ranked.matches
            )
            ORDER BY ranked.rank
        ),
        '[]'::jsonb
    )
    FROM (
        SELECT
            s.user_id,
            ROW_NUMBER() OVER (
                ORDER BY
                    COALESCE(s.score, 0) DESC,
                    COALESCE(s.wins, 0) DESC,
                    COALESCE(s.matches, 0) ASC,
                    COALESCE(
                        NULLIF(BTRIM(u.raw_user_meta_data->>'full_name'), ''),
                        NULLIF(BTRIM(u.raw_user_meta_data->>'name'), ''),
                        'Unknown'
                    ) ASC,
                    s.user_id ASC
            )::integer AS rank,
            COALESCE(
                NULLIF(BTRIM(u.raw_user_meta_data->>'full_name'), ''),
                NULLIF(BTRIM(u.raw_user_meta_data->>'name'), ''),
                'Unknown'
            ) AS display_name,
            COALESCE(s.score, 0)::integer AS score,
            COALESCE(s.wins, 0)::integer AS wins,
            COALESCE(s.losses, 0)::integer AS losses,
            COALESCE(s.draws, 0)::integer AS draws,
            COALESCE(s.matches, 0)::integer AS matches
        FROM public.ttt_player_stats AS s
        LEFT JOIN auth.users AS u ON u.id = s.user_id
    ) AS ranked
    WHERE ranked.rank <= 100 OR ranked.user_id = auth.uid();
$$;

REVOKE ALL ON FUNCTION public.ttt_get_leaderboard() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.ttt_get_leaderboard() TO authenticated;


-- ---------------------------------------------------------------------------
-- Block Puzzle score submission
-- Retain the later live-score-update implementation:
-- - same game session can update to a higher score;
-- - games_played increments only on first submission;
-- - best_score remains the maximum across sessions.
-- Remove only the dependency on ttt_player_profiles.
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.block_puzzle_submit_score(
    p_game_id uuid,
    p_score integer
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_previous_best integer := 0;
    v_best integer := 0;
    v_games integer := 0;
    v_inserted integer := 0;
    v_effective_score integer := 0;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    IF p_game_id IS NULL THEN
        RAISE EXCEPTION 'Game session is required';
    END IF;

    IF p_score IS NULL OR p_score < 1 OR p_score > 1000000 THEN
        RAISE EXCEPTION 'Invalid Block Puzzle score';
    END IF;

    SELECT COALESCE(s.best_score, 0)
      INTO v_previous_best
      FROM public.block_puzzle_player_stats AS s
     WHERE s.user_id = v_uid;

    v_previous_best := COALESCE(v_previous_best, 0);

    INSERT INTO public.block_puzzle_submissions(user_id, game_id, score)
    VALUES (v_uid, p_game_id, p_score)
    ON CONFLICT (user_id, game_id) DO NOTHING;

    GET DIAGNOSTICS v_inserted = ROW_COUNT;

    IF v_inserted = 1 THEN
        v_effective_score := p_score;
    ELSE
        UPDATE public.block_puzzle_submissions
           SET score = GREATEST(score, p_score)
         WHERE user_id = v_uid
           AND game_id = p_game_id
        RETURNING score INTO v_effective_score;

        IF v_effective_score IS NULL THEN
            RAISE EXCEPTION 'Could not update Block Puzzle game score';
        END IF;
    END IF;

    INSERT INTO public.block_puzzle_player_stats(
        user_id, best_score, games_played, best_score_at, updated_at
    )
    VALUES (
        v_uid,
        v_effective_score,
        CASE WHEN v_inserted = 1 THEN 1 ELSE 0 END,
        now(),
        now()
    )
    ON CONFLICT (user_id) DO UPDATE
       SET best_score = GREATEST(
               public.block_puzzle_player_stats.best_score,
               EXCLUDED.best_score
           ),
           games_played = public.block_puzzle_player_stats.games_played
               + CASE WHEN v_inserted = 1 THEN 1 ELSE 0 END,
           best_score_at = CASE
               WHEN EXCLUDED.best_score > public.block_puzzle_player_stats.best_score
                   THEN now()
               ELSE public.block_puzzle_player_stats.best_score_at
           END,
           updated_at = now();

    SELECT s.best_score, s.games_played
      INTO v_best, v_games
      FROM public.block_puzzle_player_stats AS s
     WHERE s.user_id = v_uid;

    RETURN jsonb_build_object(
        'best_score', COALESCE(v_best, 0),
        'games_played', COALESCE(v_games, 0),
        'is_new_best', COALESCE(v_best, 0) > v_previous_best
    );
END;
$$;

REVOKE ALL ON FUNCTION public.block_puzzle_submit_score(uuid, integer) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.block_puzzle_submit_score(uuid, integer) TO authenticated;


-- ---------------------------------------------------------------------------
-- Block Puzzle leaderboard
-- Preserve ranking, top-100/current-user behavior and response JSON shape.
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.block_puzzle_get_leaderboard()
RETURNS jsonb
LANGUAGE sql
SECURITY DEFINER
SET search_path = public, auth
AS $$
    WITH ranked AS (
        SELECT
            s.user_id,
            COALESCE(
                NULLIF(BTRIM(u.raw_user_meta_data->>'full_name'), ''),
                NULLIF(BTRIM(u.raw_user_meta_data->>'name'), ''),
                'Unknown'
            ) AS display_name,
            s.best_score,
            s.games_played,
            ROW_NUMBER() OVER (
                ORDER BY
                    s.best_score DESC,
                    s.best_score_at ASC,
                    COALESCE(
                        NULLIF(BTRIM(u.raw_user_meta_data->>'full_name'), ''),
                        NULLIF(BTRIM(u.raw_user_meta_data->>'name'), ''),
                        'Unknown'
                    ) ASC,
                    s.user_id ASC
            )::integer AS rank
        FROM public.block_puzzle_player_stats AS s
        LEFT JOIN auth.users AS u ON u.id = s.user_id
    )
    SELECT COALESCE(
        jsonb_agg(
            jsonb_build_object(
                'rank', ranked.rank,
                'user_id', ranked.user_id,
                'display_name', ranked.display_name,
                'best_score', ranked.best_score,
                'games_played', ranked.games_played
            )
            ORDER BY ranked.rank
        ),
        '[]'::jsonb
    )
    FROM ranked
    WHERE ranked.rank <= 100 OR ranked.user_id = auth.uid();
$$;

REVOKE ALL ON FUNCTION public.block_puzzle_get_leaderboard() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.block_puzzle_get_leaderboard() TO authenticated;


-- ---------------------------------------------------------------------------
-- Arrow Maze leaderboard
-- Preserve all-player output, match aggregation and ranking order.
-- ---------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.arrow_maze_get_leaderboard()
RETURNS jsonb
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $function$
    WITH player_results AS (
        SELECT
            m.player_one_id AS user_id,
            m.player_one_score AS score,
            CASE WHEN m.winner_id = m.player_one_id THEN 1 ELSE 0 END AS wins,
            CASE WHEN m.winner_id IS NULL THEN 1 ELSE 0 END AS draws,
            CASE
                WHEN m.winner_id IS NOT NULL AND m.winner_id <> m.player_one_id
                THEN 1 ELSE 0
            END AS losses
        FROM public.arrow_maze_matches AS m
        WHERE m.status = 'finished'
          AND m.player_two_id IS NOT NULL

        UNION ALL

        SELECT
            m.player_two_id AS user_id,
            m.player_two_score AS score,
            CASE WHEN m.winner_id = m.player_two_id THEN 1 ELSE 0 END AS wins,
            CASE WHEN m.winner_id IS NULL THEN 1 ELSE 0 END AS draws,
            CASE
                WHEN m.winner_id IS NOT NULL AND m.winner_id <> m.player_two_id
                THEN 1 ELSE 0
            END AS losses
        FROM public.arrow_maze_matches AS m
        WHERE m.status = 'finished'
          AND m.player_two_id IS NOT NULL
    ),
    totals AS (
        SELECT
            user_id,
            SUM(score)::integer AS score,
            SUM(wins)::integer AS wins,
            SUM(losses)::integer AS losses,
            SUM(draws)::integer AS draws,
            COUNT(*)::integer AS matches
        FROM player_results
        GROUP BY user_id
    ),
    ranked AS (
        SELECT
            ROW_NUMBER() OVER (
                ORDER BY
                    t.score DESC,
                    t.wins DESC,
                    t.matches DESC,
                    COALESCE(
                        NULLIF(BTRIM(u.raw_user_meta_data->>'full_name'), ''),
                        NULLIF(BTRIM(u.raw_user_meta_data->>'name'), ''),
                        'Unknown'
                    ) ASC,
                    t.user_id ASC
            )::integer AS rank,
            t.user_id,
            COALESCE(
                NULLIF(BTRIM(u.raw_user_meta_data->>'full_name'), ''),
                NULLIF(BTRIM(u.raw_user_meta_data->>'name'), ''),
                'Unknown'
            ) AS display_name,
            t.score,
            t.wins,
            t.losses,
            t.draws,
            t.matches
        FROM totals AS t
        LEFT JOIN auth.users AS u ON u.id = t.user_id
    )
    SELECT COALESCE(
        JSONB_AGG(
            JSONB_BUILD_OBJECT(
                'rank', rank,
                'user_id', user_id,
                'display_name', display_name,
                'score', score,
                'wins', wins,
                'losses', losses,
                'draws', draws,
                'matches', matches
            )
            ORDER BY rank
        ),
        '[]'::jsonb
    )
    FROM ranked;
$function$;

REVOKE ALL ON FUNCTION public.arrow_maze_get_leaderboard() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.arrow_maze_get_leaderboard() TO authenticated;

COMMIT;

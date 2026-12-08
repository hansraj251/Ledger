BEGIN;

-- Return every player who has completed at least one Arrow Maze multiplayer match.
-- Ranking: total score, then wins, then matches, then display name.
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
            CASE WHEN m.winner_id IS NOT NULL AND m.winner_id <> m.player_one_id THEN 1 ELSE 0 END AS losses
        FROM public.arrow_maze_matches AS m
        WHERE m.status = 'finished' AND m.player_two_id IS NOT NULL

        UNION ALL

        SELECT
            m.player_two_id AS user_id,
            m.player_two_score AS score,
            CASE WHEN m.winner_id = m.player_two_id THEN 1 ELSE 0 END AS wins,
            CASE WHEN m.winner_id IS NULL THEN 1 ELSE 0 END AS draws,
            CASE WHEN m.winner_id IS NOT NULL AND m.winner_id <> m.player_two_id THEN 1 ELSE 0 END AS losses
        FROM public.arrow_maze_matches AS m
        WHERE m.status = 'finished' AND m.player_two_id IS NOT NULL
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
                ORDER BY t.score DESC, t.wins DESC, t.matches DESC, p.display_name ASC
            )::integer AS rank,
            t.user_id,
            p.display_name,
            t.score,
            t.wins,
            t.losses,
            t.draws,
            t.matches
        FROM totals AS t
        JOIN public.ttt_player_profiles AS p ON p.user_id = t.user_id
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

-- Generate a shuffled 10x7 board with a balanced direction distribution.
-- Greedy neighbour balancing avoids large same-direction clusters while keeping
-- cell placement random and all 70 cells occupied.
CREATE OR REPLACE FUNCTION public.arrow_maze_make_board()
RETURNS jsonb
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path TO 'public', 'auth'
AS $function$
DECLARE
    v_board jsonb := '[]'::jsonb;
    v_assigned text[] := array_fill(NULL::text, ARRAY[70]);
    v_directions text[] := ARRAY['UP', 'DOWN', 'LEFT', 'RIGHT'];
    v_counts integer[] := ARRAY[18, 18, 17, 17];
    v_best_indices integer[];
    v_cell integer;
    v_row integer;
    v_col integer;
    v_dir_index integer;
    v_neighbor_row integer;
    v_neighbor_col integer;
    v_neighbor_index integer;
    v_penalty integer;
    v_best_penalty integer;
    v_pick integer;
BEGIN
    FOR v_cell IN
        SELECT g.cell_number
        FROM generate_series(0, 69) AS g(cell_number)
        ORDER BY random()
    LOOP
        v_row := v_cell / 7;
        v_col := v_cell % 7;
        v_best_penalty := 2147483647;
        v_best_indices := ARRAY[]::integer[];

        FOR v_dir_index IN 1..4 LOOP
            IF v_counts[v_dir_index] <= 0 THEN
                CONTINUE;
            END IF;

            v_penalty := 0;

            FOR v_neighbor_row IN GREATEST(0, v_row - 1)..LEAST(9, v_row + 1) LOOP
                FOR v_neighbor_col IN GREATEST(0, v_col - 1)..LEAST(6, v_col + 1) LOOP
                    v_neighbor_index := v_neighbor_row * 7 + v_neighbor_col + 1;

                    IF v_neighbor_index <> v_cell + 1
                       AND v_assigned[v_neighbor_index] = v_directions[v_dir_index] THEN
                        v_penalty := v_penalty + 1;
                    END IF;
                END LOOP;
            END LOOP;

            IF v_penalty < v_best_penalty THEN
                v_best_penalty := v_penalty;
                v_best_indices := ARRAY[v_dir_index];
            ELSIF v_penalty = v_best_penalty THEN
                v_best_indices := array_append(v_best_indices, v_dir_index);
            END IF;
        END LOOP;

        v_pick := 1 + floor(random() * array_length(v_best_indices, 1))::integer;
        v_dir_index := v_best_indices[v_pick];

        v_assigned[v_cell + 1] := v_directions[v_dir_index];
        v_counts[v_dir_index] := v_counts[v_dir_index] - 1;

        v_board := v_board || jsonb_build_array(
            jsonb_build_object(
                'id', v_cell + 1,
                'row', v_row,
                'column', v_col,
                'direction', v_directions[v_dir_index]
            )
        );
    END LOOP;

    RETURN v_board;
END;
$function$;

COMMIT;

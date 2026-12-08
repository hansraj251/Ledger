BEGIN;

-- Keep all 70 cells occupied, but assign every arrow an independent random
-- direction. Blocked moves already reverse the arrow, so the board does not
-- need a pre-arranged directional clearing order.
CREATE OR REPLACE FUNCTION public.arrow_maze_make_board()
RETURNS jsonb
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path TO 'public', 'auth'
AS $function$
DECLARE
    v_board jsonb := '[]'::jsonb;
    v_cell integer;
    v_direction text;
    v_directions text[] := ARRAY['UP', 'DOWN', 'LEFT', 'RIGHT'];
BEGIN
    FOR v_cell IN
        SELECT g.cell_number
        FROM generate_series(0, 69) AS g(cell_number)
        ORDER BY random()
    LOOP
        v_direction := v_directions[1 + floor(random() * 4)::integer];
        v_board := v_board || jsonb_build_array(jsonb_build_object(
            'id', v_cell + 1,
            'row', v_cell / 7,
            'column', v_cell % 7,
            'direction', v_direction
        ));
    END LOOP;

    RETURN v_board;
END;
$function$;

COMMIT;

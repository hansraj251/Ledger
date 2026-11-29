-- Tic Tac Toe: automatically fill the final empty cell with the next player's symbol.
-- Applies to both 3x3 and 4x4 boards. Existing three-consecutive-symbol win rule is preserved.

CREATE OR REPLACE FUNCTION public.ttt_make_move(p_game_id uuid, p_position integer)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'auth'
AS $function$
declare
    v_uid uuid := auth.uid();
    v_game public.ttt_games%rowtype;
    v_symbol text;
    v_next uuid;
    v_auto_symbol text;
    v_auto_position integer;
    v_winner_symbol text;
    v_winner uuid;
    v_loser uuid;
    v_size integer;
    v_row integer;
    v_col integer;
    v_dir integer;
    v_dr integer;
    v_dc integer;
    v_i1 integer;
    v_i2 integer;
    v_i3 integer;
    v_directions_row integer[] := array[0, 1, 1, 1];
    v_directions_col integer[] := array[1, 0, 1, -1];
begin
    if v_uid is null then
        raise exception 'Authentication required';
    end if;

    select * into v_game
    from public.ttt_games
    where id = p_game_id
    for update;

    if not found then
        raise exception 'Game not found';
    end if;

    if v_game.player_x <> v_uid and v_game.player_o <> v_uid then
        raise exception 'You are not a participant in this game';
    end if;

    if v_game.status <> 'active' then
        raise exception 'Game is not active';
    end if;

    if v_game.expires_at <= now() then
        update public.ttt_games
        set status = 'expired', updated_at = now()
        where id = p_game_id;
        return public.ttt_snapshot(p_game_id);
    end if;

    if v_game.current_turn <> v_uid then
        raise exception 'It is not your turn';
    end if;

    v_size := v_game.board_size;

    if p_position < 0 or p_position >= v_size * v_size then
        raise exception 'Invalid board position';
    end if;

    v_symbol := case when v_game.player_x = v_uid then 'X' else 'O' end;

    if v_game.board[p_position + 1] is not null then
        raise exception 'Cell is already occupied';
    end if;

    -- Apply the move submitted by the player whose turn it is.
    v_game.board[p_position + 1] := v_symbol;

    insert into public.ttt_game_moves(game_id, player_id, symbol, position)
    values (p_game_id, v_uid, v_symbol, p_position);

    v_next := case
        when v_uid = v_game.player_x then v_game.player_o
        else v_game.player_x
    end;

    -- If exactly one cell remains, automatically fill it for the next player.
    -- Record this as a normal move so the move history remains consistent.
    if array_position(v_game.board, null) is not null then
        v_auto_position := null;

        for v_i1 in 1..(v_size * v_size) loop
            if v_game.board[v_i1] is null then
                v_auto_position := v_i1 - 1;
                exit;
            end if;
        end loop;

        if v_auto_position is not null then
            -- Only auto-fill when this is the final empty cell.
            if (
                select count(*)
                from unnest(v_game.board) as cell
                where cell is null
            ) = 1 then
                v_auto_symbol := case
                    when v_next = v_game.player_x then 'X'
                    else 'O'
                end;

                v_game.board[v_auto_position + 1] := v_auto_symbol;

                insert into public.ttt_game_moves(game_id, player_id, symbol, position)
                values (p_game_id, v_next, v_auto_symbol, v_auto_position);
            end if;
        end if;
    end if;

    -- Three consecutive same symbols win on both 3x3 and 4x4 boards.
    for v_row in 0..(v_size - 1) loop
        for v_col in 0..(v_size - 1) loop
            for v_dir in 1..4 loop
                v_dr := v_directions_row[v_dir];
                v_dc := v_directions_col[v_dir];

                if v_row + 2 * v_dr >= 0 and v_row + 2 * v_dr < v_size
                   and v_col + 2 * v_dc >= 0 and v_col + 2 * v_dc < v_size then
                    v_i1 := v_row * v_size + v_col + 1;
                    v_i2 := (v_row + v_dr) * v_size + (v_col + v_dc) + 1;
                    v_i3 := (v_row + 2 * v_dr) * v_size + (v_col + 2 * v_dc) + 1;

                    if v_game.board[v_i1] is not null
                       and v_game.board[v_i1] = v_game.board[v_i2]
                       and v_game.board[v_i2] = v_game.board[v_i3] then
                        v_winner_symbol := v_game.board[v_i1];
                        exit;
                    end if;
                end if;
            end loop;
            exit when v_winner_symbol is not null;
        end loop;
        exit when v_winner_symbol is not null;
    end loop;

    if v_winner_symbol is not null then
        v_winner := case
            when v_winner_symbol = 'X' then v_game.player_x
            else v_game.player_o
        end;
        v_loser := case
            when v_winner = v_game.player_x then v_game.player_o
            else v_game.player_x
        end;

        update public.ttt_games
        set board = v_game.board,
            status = 'finished',
            winner_id = v_winner,
            current_turn = null,
            updated_at = now()
        where id = p_game_id;

        insert into public.ttt_player_stats(user_id, wins, losses, matches, score)
        values (v_winner, 1, 0, 1, case when v_size = 3 then 1 else 2 end)
        on conflict (user_id) do update
        set wins = public.ttt_player_stats.wins + 1,
            matches = public.ttt_player_stats.matches + 1,
            score = public.ttt_player_stats.score + excluded.score,
            updated_at = now();

        insert into public.ttt_player_stats(user_id, wins, losses, matches, score)
        values (v_loser, 0, 1, 1, 0)
        on conflict (user_id) do update
        set losses = public.ttt_player_stats.losses + 1,
            matches = public.ttt_player_stats.matches + 1,
            updated_at = now();

    elsif array_position(v_game.board, null) is null then
        update public.ttt_games
        set board = v_game.board,
            status = 'finished',
            winner_id = null,
            current_turn = null,
            updated_at = now()
        where id = p_game_id;

        insert into public.ttt_player_stats(user_id, draws, matches, score)
        values (v_game.player_x, 1, 1, 0), (v_game.player_o, 1, 1, 0)
        on conflict (user_id) do update
        set draws = public.ttt_player_stats.draws + 1,
            matches = public.ttt_player_stats.matches + 1,
            updated_at = now();

    else
        update public.ttt_games
        set board = v_game.board,
            current_turn = v_next,
            updated_at = now()
        where id = p_game_id;
    end if;

    return public.ttt_snapshot(p_game_id);
end;
$function$;

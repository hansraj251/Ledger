-- Tic Tac Toe: 45-second server-enforced turn timeout.
-- A player who does not move within 45 seconds loses; the other player wins.
-- Keeps existing 3x3/4x4 scoring and the three-consecutive-symbol win rule.

begin;

alter table public.ttt_games
    add column if not exists turn_started_at timestamptz;

-- Existing active matches use their last update time as the best available
-- approximation of when the current turn began.
update public.ttt_games
set turn_started_at = coalesce(turn_started_at, updated_at, now())
where status = 'active' and current_turn is not null;

create or replace function public.ttt_set_turn_started_at()
returns trigger
language plpgsql
set search_path to 'public'
as $function$
begin
    if tg_op = 'INSERT' then
        if new.status = 'active' and new.current_turn is not null then
            new.turn_started_at := coalesce(new.turn_started_at, now());
        else
            new.turn_started_at := null;
        end if;
        return new;
    end if;

    if new.status = 'active' and new.current_turn is not null then
        if old.status is distinct from 'active'
           or old.current_turn is distinct from new.current_turn then
            new.turn_started_at := now();
        else
            new.turn_started_at := coalesce(old.turn_started_at, new.updated_at, now());
        end if;
    else
        new.turn_started_at := null;
    end if;
    return new;
end;
$function$;

drop trigger if exists trg_ttt_set_turn_started_at on public.ttt_games;
create trigger trg_ttt_set_turn_started_at
before insert or update of status, current_turn
on public.ttt_games
for each row
execute function public.ttt_set_turn_started_at();

-- Internal helper. It is deliberately not executable directly by client roles.
-- The caller's SECURITY DEFINER RPCs invoke it while processing game requests.
create or replace function public.ttt_process_turn_timeout(p_game_id uuid)
returns boolean
language plpgsql
security definer
set search_path to 'public', 'auth'
as $function$
declare
    v_game public.ttt_games%rowtype;
    v_loser uuid;
    v_winner uuid;
    v_score integer;
begin
    select * into v_game
    from public.ttt_games
    where id = p_game_id
    for update;

    if not found
       or v_game.status <> 'active'
       or v_game.player_o is null
       or v_game.current_turn is null then
        return false;
    end if;

    if coalesce(v_game.turn_started_at, v_game.updated_at, now())
       > now() - interval '45 seconds' then
        return false;
    end if;

    v_loser := v_game.current_turn;
    v_winner := case
        when v_loser = v_game.player_x then v_game.player_o
        else v_game.player_x
    end;
    v_score := case when v_game.board_size = 3 then 1 else 2 end;

    -- The row lock plus active-status check makes timeout settlement idempotent.
    update public.ttt_games
    set status = 'finished',
        winner_id = v_winner,
        current_turn = null,
        turn_started_at = null,
        updated_at = now()
    where id = p_game_id and status = 'active';

    if not found then
        return false;
    end if;

    insert into public.ttt_player_stats(user_id, wins, losses, matches, score)
    values (v_winner, 1, 0, 1, v_score)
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

    return true;
end;
$function$;

revoke all on function public.ttt_process_turn_timeout(uuid) from public;
revoke all on function public.ttt_process_turn_timeout(uuid) from anon;
revoke all on function public.ttt_process_turn_timeout(uuid) from authenticated;

-- Expose the turn start timestamp in snapshots (older clients safely ignore it).
create or replace function public.ttt_snapshot(p_game_id uuid)
returns jsonb
language sql
security definer
set search_path to 'public', 'auth'
as $function$
    select jsonb_build_object(
        'id', g.id,
        'invite_code', g.invite_code,
        'status', g.status,
        'player_x', g.player_x,
        'player_o', g.player_o,
        'current_turn', g.current_turn,
        'board', to_jsonb(g.board),
        'winner_id', g.winner_id,
        'created_at', g.created_at,
        'updated_at', g.updated_at,
        'expires_at', g.expires_at,
        'board_size', g.board_size,
        'turn_started_at', g.turn_started_at
    )
    from public.ttt_games g
    where g.id = p_game_id;
$function$;

-- Any participant polling/reopening a game causes the server to settle an
-- overdue turn. App-side polling is added in the companion Kotlin patch.
create or replace function public.ttt_get_game(p_game_id uuid)
returns jsonb
language plpgsql
security definer
set search_path to 'public', 'auth'
as $function$
declare
    v_uid uuid := auth.uid();
begin
    if v_uid is null then
        raise exception 'Authentication required';
    end if;

    if not exists (
        select 1
        from public.ttt_games
        where id = p_game_id
          and (player_x = v_uid or player_o = v_uid)
    ) then
        raise exception 'Game not found or access denied';
    end if;

    update public.ttt_games
    set status = 'expired',
        current_turn = null,
        turn_started_at = null,
        updated_at = now()
    where id = p_game_id
      and status in ('waiting', 'active')
      and expires_at <= now();

    perform public.ttt_process_turn_timeout(p_game_id);

    return public.ttt_snapshot(p_game_id);
end;
$function$;

-- Preserve voluntary forfeit, but first settle an overdue turn. If the game
-- already ended (including by timeout), return its result without changing stats.
create or replace function public.ttt_forfeit_game(p_game_id uuid)
returns jsonb
language plpgsql
security definer
set search_path to 'public', 'auth'
as $function$
declare
    v_uid uuid := auth.uid();
    v_game public.ttt_games%rowtype;
    v_winner uuid;
    v_score integer;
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

    if v_game.status <> 'active' or v_game.player_o is null then
        return public.ttt_snapshot(p_game_id);
    end if;

    if v_game.expires_at <= now() then
        update public.ttt_games
        set status = 'expired',
            current_turn = null,
            turn_started_at = null,
            updated_at = now()
        where id = p_game_id;
        return public.ttt_snapshot(p_game_id);
    end if;

    if public.ttt_process_turn_timeout(p_game_id) then
        return public.ttt_snapshot(p_game_id);
    end if;

    -- Reload after timeout processing; a completed result must never be overwritten.
    select * into v_game
    from public.ttt_games
    where id = p_game_id
    for update;

    if v_game.status <> 'active' then
        return public.ttt_snapshot(p_game_id);
    end if;

    v_winner := case
        when v_game.player_x = v_uid then v_game.player_o
        else v_game.player_x
    end;
    v_score := case when v_game.board_size = 3 then 1 else 2 end;

    update public.ttt_games
    set status = 'finished',
        winner_id = v_winner,
        current_turn = null,
        turn_started_at = null,
        updated_at = now()
    where id = p_game_id and status = 'active';

    if not found then
        return public.ttt_snapshot(p_game_id);
    end if;

    insert into public.ttt_player_stats(user_id, wins, losses, matches, score)
    values (v_winner, 1, 0, 1, v_score)
    on conflict (user_id) do update
    set wins = public.ttt_player_stats.wins + 1,
        matches = public.ttt_player_stats.matches + 1,
        score = public.ttt_player_stats.score + excluded.score,
        updated_at = now();

    insert into public.ttt_player_stats(user_id, wins, losses, matches, score)
    values (v_uid, 0, 1, 1, 0)
    on conflict (user_id) do update
    set losses = public.ttt_player_stats.losses + 1,
        matches = public.ttt_player_stats.matches + 1,
        updated_at = now();

    return public.ttt_snapshot(p_game_id);
end;
$function$;

-- Apply timeout before accepting a move. A move submitted after the deadline
-- cannot rescue the timed-out player or reverse the timeout result.
create or replace function public.ttt_make_move(p_game_id uuid, p_position integer)
returns jsonb
language plpgsql
security definer
set search_path to 'public', 'auth'
as $function$
declare
    v_uid uuid := auth.uid();
    v_game public.ttt_games%rowtype;
    v_symbol text;
    v_next uuid;
    v_auto_symbol text;
    v_auto_position integer;
    v_empty_count integer;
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
        set status = 'expired',
            current_turn = null,
            turn_started_at = null,
            updated_at = now()
        where id = p_game_id;
        return public.ttt_snapshot(p_game_id);
    end if;

    if public.ttt_process_turn_timeout(p_game_id) then
        return public.ttt_snapshot(p_game_id);
    end if;

    -- Reload row after timeout check, retaining the row lock.
    select * into v_game
    from public.ttt_games
    where id = p_game_id
    for update;

    if v_game.status <> 'active' then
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

    -- Apply the player's move.
    v_game.board[p_position + 1] := v_symbol;

    insert into public.ttt_game_moves(game_id, player_id, symbol, position)
    values (p_game_id, v_uid, v_symbol, p_position);

    v_next := case
        when v_uid = v_game.player_x then v_game.player_o
        else v_game.player_x
    end;

    -- Automatically fill the final remaining cell for the next player.
    select count(*) into v_empty_count
    from unnest(v_game.board) as cells(cell)
    where cell is null;

    if v_empty_count = 1 then
        for v_i1 in 1..(v_size * v_size) loop
            if v_game.board[v_i1] is null then
                v_auto_position := v_i1 - 1;
                exit;
            end if;
        end loop;

        v_auto_symbol := case
            when v_next = v_game.player_x then 'X'
            else 'O'
        end;

        v_game.board[v_auto_position + 1] := v_auto_symbol;

        insert into public.ttt_game_moves(game_id, player_id, symbol, position)
        values (p_game_id, v_next, v_auto_symbol, v_auto_position);
    end if;

    -- Three consecutive same symbols win on both board sizes.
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
            turn_started_at = null,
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
            turn_started_at = null,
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

commit;

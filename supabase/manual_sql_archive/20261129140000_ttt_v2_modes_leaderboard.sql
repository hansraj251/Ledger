-- Align Ledger Tic Tac Toe V2: 3x3 + 4x4, player names and points leaderboard.
-- Apply once in Supabase SQL Editor after the existing Tic Tac Toe migrations.

begin;

alter table public.ttt_games
    add column if not exists board_size integer not null default 3;

alter table public.ttt_games
    drop constraint if exists ttt_board_length;

alter table public.ttt_games
    drop constraint if exists ttt_games_board_size_check;

alter table public.ttt_games
    add constraint ttt_games_board_size_check
    check (board_size in (3, 4) and array_length(board, 1) = board_size * board_size);

alter table public.ttt_matchmaking_queue
    add column if not exists board_size integer not null default 3;

alter table public.ttt_matchmaking_queue
    drop constraint if exists ttt_matchmaking_queue_board_size_check;

alter table public.ttt_matchmaking_queue
    add constraint ttt_matchmaking_queue_board_size_check check (board_size in (3, 4));

alter table public.ttt_player_stats
    add column if not exists score integer not null default 0;

alter table public.ttt_player_stats
    drop constraint if exists ttt_player_stats_score_check;

alter table public.ttt_player_stats
    add constraint ttt_player_stats_score_check check (score >= 0);

-- Existing completed games were 3x3, so each historic win is worth one point.
update public.ttt_player_stats
set score = wins
where score = 0 and wins > 0;

create table if not exists public.ttt_player_profiles (
    user_id uuid primary key references auth.users(id) on delete cascade,
    display_name text not null,
    updated_at timestamptz not null default now(),
    constraint ttt_player_profiles_name_length check (
        char_length(trim(display_name)) between 2 and 24
    )
);

alter table public.ttt_player_profiles enable row level security;
drop policy if exists ttt_profiles_read_own on public.ttt_player_profiles;
create policy ttt_profiles_read_own on public.ttt_player_profiles
    for select to authenticated using (user_id = auth.uid());
revoke all on public.ttt_player_profiles from anon, authenticated;
grant select on public.ttt_player_profiles to authenticated;

create or replace function public.ttt_get_profile()
returns jsonb
language sql
security definer
set search_path = public, auth
as $$
    select jsonb_build_object('display_name', p.display_name)
    from public.ttt_player_profiles p
    where p.user_id = auth.uid()
    union all
    select jsonb_build_object('display_name', null)
    where auth.uid() is not null
      and not exists (select 1 from public.ttt_player_profiles p where p.user_id = auth.uid())
    limit 1;
$$;

create or replace function public.ttt_set_display_name(p_display_name text)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_name text := trim(coalesce(p_display_name, ''));
begin
    if auth.uid() is null then raise exception 'Authentication required'; end if;
    if char_length(v_name) < 2 or char_length(v_name) > 24 then
        raise exception 'Player name must be 2 to 24 characters';
    end if;

    insert into public.ttt_player_profiles(user_id, display_name, updated_at)
    values (auth.uid(), v_name, now())
    on conflict (user_id) do update
    set display_name = excluded.display_name, updated_at = now();

    return jsonb_build_object('display_name', v_name);
end;
$$;

create or replace function public.ttt_get_leaderboard()
returns jsonb
language sql
security definer
set search_path = public, auth
as $$
    select coalesce(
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
            ) order by ranked.rank
        ),
        '[]'::jsonb
    )
    from (
        select
            p.user_id,
            row_number() over (
                order by coalesce(s.score, 0) desc,
                         coalesce(s.wins, 0) desc,
                         coalesce(s.matches, 0) asc,
                         p.display_name asc
            )::integer as rank,
            p.display_name,
            coalesce(s.score, 0)::integer as score,
            coalesce(s.wins, 0)::integer as wins,
            coalesce(s.losses, 0)::integer as losses,
            coalesce(s.draws, 0)::integer as draws,
            coalesce(s.matches, 0)::integer as matches
        from public.ttt_player_profiles p
        left join public.ttt_player_stats s on s.user_id = p.user_id
    ) ranked
    where ranked.rank <= 100 or ranked.user_id = auth.uid();
$$;

create or replace function public.ttt_snapshot(p_game_id uuid)
returns jsonb
language sql
security definer
set search_path = public, auth
as $$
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
        'board_size', g.board_size
    )
    from public.ttt_games g
    where g.id = p_game_id;
$$;

-- Board-size-aware RPC. Keep a no-argument 3x3 wrapper for older app versions.
create or replace function public.ttt_join_random_match(p_board_size integer)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_uid uuid := auth.uid();
    v_opponent uuid;
    v_game_id uuid;
begin
    if v_uid is null then raise exception 'Authentication required'; end if;
    if p_board_size not in (3, 4) then raise exception 'Unsupported board size'; end if;

    perform pg_advisory_xact_lock(91421, 1);

    update public.ttt_games set status = 'expired', updated_at = now()
    where status = 'waiting' and expires_at <= now();

    update public.ttt_games set status = 'expired', updated_at = now()
    where status = 'active' and expires_at <= now();

    select id into v_game_id
    from public.ttt_games
    where status = 'active' and (player_x = v_uid or player_o = v_uid)
    order by updated_at desc limit 1;

    if v_game_id is not null then
        return jsonb_build_object('status', 'matched', 'game', public.ttt_snapshot(v_game_id));
    end if;

    if exists (
        select 1 from public.ttt_games
        where status = 'waiting' and player_x = v_uid and expires_at > now()
    ) then
        raise exception 'You already have an open invite room';
    end if;

    delete from public.ttt_matchmaking_queue q
    where exists (
        select 1 from public.ttt_games g
        where g.status = 'active' and (g.player_x = q.user_id or g.player_o = q.user_id)
    ) or exists (
        select 1 from public.ttt_games g
        where g.status = 'waiting' and g.player_x = q.user_id and g.expires_at > now()
    );

    delete from public.ttt_matchmaking_queue
    where joined_at < now() - interval '10 minutes';

    if exists (select 1 from public.ttt_matchmaking_queue where user_id = v_uid) then
        update public.ttt_matchmaking_queue
        set board_size = p_board_size, joined_at = now()
        where user_id = v_uid;
        return jsonb_build_object('status', 'waiting');
    end if;

    select q.user_id into v_opponent
    from public.ttt_matchmaking_queue q
    where q.user_id <> v_uid and q.board_size = p_board_size
    order by q.joined_at
    limit 1
    for update skip locked;

    if v_opponent is null then
        insert into public.ttt_matchmaking_queue(user_id, board_size)
        values (v_uid, p_board_size)
        on conflict (user_id) do update
        set board_size = excluded.board_size, joined_at = now();
        return jsonb_build_object('status', 'waiting');
    end if;

    delete from public.ttt_matchmaking_queue where user_id in (v_uid, v_opponent);

    if random() < 0.5 then
        insert into public.ttt_games(status, player_x, player_o, current_turn, board_size, board)
        values ('active', v_uid, v_opponent, v_uid, p_board_size,
                array_fill(null::text, array[p_board_size * p_board_size]))
        returning id into v_game_id;
    else
        insert into public.ttt_games(status, player_x, player_o, current_turn, board_size, board)
        values ('active', v_opponent, v_uid, v_opponent, p_board_size,
                array_fill(null::text, array[p_board_size * p_board_size]))
        returning id into v_game_id;
    end if;

    return jsonb_build_object('status', 'matched', 'game', public.ttt_snapshot(v_game_id));
end;
$$;

-- Board-size-aware invite RPC. Keep a no-argument 3x3 wrapper for older app versions.
create or replace function public.ttt_create_invite(p_board_size integer)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_uid uuid := auth.uid();
    v_game_id uuid;
    v_existing_game_id uuid;
    v_existing_size integer;
    v_code text;
begin
    if v_uid is null then raise exception 'Authentication required'; end if;
    if p_board_size not in (3, 4) then raise exception 'Unsupported board size'; end if;

    perform pg_advisory_xact_lock(91421, 1);

    update public.ttt_games set status = 'expired', updated_at = now()
    where status = 'waiting' and expires_at <= now();

    update public.ttt_games set status = 'expired', updated_at = now()
    where status = 'active' and expires_at <= now();

    if exists (
        select 1 from public.ttt_games
        where status = 'active' and (player_x = v_uid or player_o = v_uid)
    ) then raise exception 'Finish your active match before creating an invite'; end if;

    delete from public.ttt_matchmaking_queue where user_id = v_uid;

    select id, board_size into v_existing_game_id, v_existing_size
    from public.ttt_games
    where status = 'waiting' and player_x = v_uid and expires_at > now()
    order by created_at desc limit 1;

    if v_existing_game_id is not null then
        if v_existing_size <> p_board_size then
            raise exception 'You already have an open invite room for another board size';
        end if;
        return public.ttt_snapshot(v_existing_game_id);
    end if;

    loop
        v_code := upper(substr(replace(gen_random_uuid()::text, '-', ''), 1, 6));
        exit when not exists (select 1 from public.ttt_games where invite_code = v_code);
    end loop;

    insert into public.ttt_games(status, player_x, invite_code, expires_at, board_size, board)
    values (
        'waiting', v_uid, v_code, now() + interval '30 minutes',
        p_board_size, array_fill(null::text, array[p_board_size * p_board_size])
    )
    returning id into v_game_id;

    return public.ttt_snapshot(v_game_id);
end;
$$;

create or replace function public.ttt_join_invite(p_code text)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_uid uuid := auth.uid();
    v_game_id uuid;
begin
    if v_uid is null then raise exception 'Authentication required'; end if;
    perform pg_advisory_xact_lock(91421, 1);
    if nullif(trim(p_code), '') is null then raise exception 'Enter a room code'; end if;

    update public.ttt_games
    set status = 'expired', updated_at = now()
    where status = 'active' and expires_at <= now();

    if exists (
        select 1 from public.ttt_games
        where status = 'active' and (player_x = v_uid or player_o = v_uid)
    ) then raise exception 'Finish your active match before joining another game'; end if;

    select id into v_game_id
    from public.ttt_games
    where invite_code = upper(trim(p_code))
      and status = 'waiting'
      and expires_at > now()
      and player_x <> v_uid
    for update;

    if v_game_id is null then raise exception 'Room code is invalid, expired, or already full'; end if;

    delete from public.ttt_matchmaking_queue where user_id = v_uid;
    update public.ttt_games set status = 'cancelled', updated_at = now()
    where status = 'waiting' and player_x = v_uid and id <> v_game_id;

    update public.ttt_games
    set player_o = v_uid,
        status = 'active',
        current_turn = case when random() < 0.5 then player_x else v_uid end,
        expires_at = now() + interval '24 hours',
        updated_at = now()
    where id = v_game_id;

    return public.ttt_snapshot(v_game_id);
end;
$$;

create or replace function public.ttt_get_game(p_game_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare v_uid uuid := auth.uid();
begin
    if v_uid is null then raise exception 'Authentication required'; end if;
    if not exists (
        select 1 from public.ttt_games
        where id = p_game_id and (player_x = v_uid or player_o = v_uid)
    ) then raise exception 'Game not found or access denied'; end if;
    update public.ttt_games set status = 'expired', updated_at = now()
    where id = p_game_id and status in ('waiting', 'active') and expires_at <= now();
    return public.ttt_snapshot(p_game_id);
end;
$$;

create or replace function public.ttt_make_move(p_game_id uuid, p_position integer)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_uid uuid := auth.uid();
    v_game public.ttt_games%rowtype;
    v_symbol text;
    v_next uuid;
    v_winner_symbol text;
    v_winner uuid;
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
    if v_uid is null then raise exception 'Authentication required'; end if;

    select * into v_game from public.ttt_games
    where id = p_game_id for update;
    if not found then raise exception 'Game not found'; end if;
    if v_game.player_x <> v_uid and v_game.player_o <> v_uid then
        raise exception 'You are not a participant in this game';
    end if;
    if v_game.status <> 'active' then raise exception 'Game is not active'; end if;
    if v_game.expires_at <= now() then
        update public.ttt_games set status = 'expired', updated_at = now() where id = p_game_id;
        return public.ttt_snapshot(p_game_id);
    end if;
    if v_game.current_turn <> v_uid then raise exception 'It is not your turn'; end if;

    v_size := v_game.board_size;
    if p_position < 0 or p_position >= v_size * v_size then
        raise exception 'Invalid board position';
    end if;

    v_symbol := case when v_game.player_x = v_uid then 'X' else 'O' end;
    if v_game.board[p_position + 1] is not null then raise exception 'Cell is already occupied'; end if;

    v_game.board[p_position + 1] := v_symbol;
    insert into public.ttt_game_moves(game_id, player_id, symbol, position)
    values (p_game_id, v_uid, v_symbol, p_position);

    -- Three consecutive symbols win on both 3x3 and 4x4 boards.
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
        v_winner := case when v_winner_symbol = 'X' then v_game.player_x else v_game.player_o end;

        update public.ttt_games
        set board = v_game.board, status = 'finished', winner_id = v_winner,
            current_turn = null, updated_at = now()
        where id = p_game_id;

        insert into public.ttt_player_stats(user_id, wins, losses, matches, score)
        values (v_winner, 1, 0, 1, case when v_size = 3 then 1 else 2 end)
        on conflict (user_id) do update
        set wins = public.ttt_player_stats.wins + 1,
            matches = public.ttt_player_stats.matches + 1,
            score = public.ttt_player_stats.score + excluded.score,
            updated_at = now();

        insert into public.ttt_player_stats(user_id, wins, losses, matches, score)
        values (
            case when v_winner = v_game.player_x then v_game.player_o else v_game.player_x end,
            0, 1, 1, 0
        )
        on conflict (user_id) do update
        set losses = public.ttt_player_stats.losses + 1,
            matches = public.ttt_player_stats.matches + 1,
            updated_at = now();

    elsif array_position(v_game.board, null) is null then
        update public.ttt_games
        set board = v_game.board, status = 'finished', winner_id = null,
            current_turn = null, updated_at = now()
        where id = p_game_id;

        insert into public.ttt_player_stats(user_id, draws, matches, score)
        values (v_game.player_x, 1, 1, 0), (v_game.player_o, 1, 1, 0)
        on conflict (user_id) do update
        set draws = public.ttt_player_stats.draws + 1,
            matches = public.ttt_player_stats.matches + 1,
            updated_at = now();
    else
        v_next := case when v_uid = v_game.player_x then v_game.player_o else v_game.player_x end;
        update public.ttt_games
        set board = v_game.board, current_turn = v_next, updated_at = now()
        where id = p_game_id;
    end if;

    return public.ttt_snapshot(p_game_id);
end;
$$;

-- Forfeit is also scored exactly once by locking the active game row.
create or replace function public.ttt_forfeit_game(p_game_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_uid uuid := auth.uid();
    v_game public.ttt_games%rowtype;
    v_winner uuid;
begin
    if v_uid is null then raise exception 'Authentication required'; end if;

    select * into v_game
    from public.ttt_games
    where id = p_game_id
    for update;

    if not found then raise exception 'Game not found'; end if;
    if v_game.player_x <> v_uid and v_game.player_o <> v_uid then
        raise exception 'You are not a participant in this game';
    end if;
    if v_game.status <> 'active' or v_game.player_o is null then
        raise exception 'This match is no longer active';
    end if;

    if v_game.expires_at <= now() then
        update public.ttt_games set status = 'expired', updated_at = now()
        where id = p_game_id;
        return public.ttt_snapshot(p_game_id);
    end if;

    v_winner := case when v_game.player_x = v_uid then v_game.player_o else v_game.player_x end;

    update public.ttt_games
    set status = 'finished', winner_id = v_winner, current_turn = null, updated_at = now()
    where id = p_game_id;

    insert into public.ttt_player_stats(user_id, wins, losses, matches, score)
    values (v_winner, 1, 0, 1, case when v_game.board_size = 3 then 1 else 2 end)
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
$$;

-- Backward-compatible 3x3 entry points for clients that still send no parameters.
create or replace function public.ttt_join_random_match()
returns jsonb
language sql
security definer
set search_path = public, auth
as $$
    select public.ttt_join_random_match(3);
$$;

create or replace function public.ttt_create_invite()
returns jsonb
language sql
security definer
set search_path = public, auth
as $$
    select public.ttt_create_invite(3);
$$;

-- Keep RPC access authenticated-only.
revoke all on function public.ttt_get_profile() from public, anon;
grant execute on function public.ttt_get_profile() to authenticated;
revoke all on function public.ttt_set_display_name(text) from public, anon;
grant execute on function public.ttt_set_display_name(text) to authenticated;
revoke all on function public.ttt_get_leaderboard() from public, anon;
grant execute on function public.ttt_get_leaderboard() to authenticated;

revoke all on function public.ttt_join_random_match(integer) from public, anon;
grant execute on function public.ttt_join_random_match(integer) to authenticated;
revoke all on function public.ttt_join_random_match() from public, anon;
grant execute on function public.ttt_join_random_match() to authenticated;
revoke all on function public.ttt_create_invite(integer) from public, anon;
grant execute on function public.ttt_create_invite(integer) to authenticated;
revoke all on function public.ttt_create_invite() from public, anon;
grant execute on function public.ttt_create_invite() to authenticated;
revoke all on function public.ttt_join_invite(text) from public, anon;
grant execute on function public.ttt_join_invite(text) to authenticated;
revoke all on function public.ttt_get_game(uuid) from public, anon;
grant execute on function public.ttt_get_game(uuid) to authenticated;
revoke all on function public.ttt_make_move(uuid, integer) from public, anon;
grant execute on function public.ttt_make_move(uuid, integer) to authenticated;
revoke all on function public.ttt_forfeit_game(uuid) from public, anon;
grant execute on function public.ttt_forfeit_game(uuid) to authenticated;

commit;

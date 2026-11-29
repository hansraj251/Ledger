-- Align Ledger: authenticated online Tic Tac Toe foundation.
-- All game mutations are performed through SECURITY DEFINER RPCs.
-- Matchmaking and invite operations share one transaction-level lock so a user
-- cannot be assigned to overlapping games through concurrent entry points.

create table if not exists public.ttt_matchmaking_queue (
    user_id uuid primary key references auth.users(id) on delete cascade,
    joined_at timestamptz not null default now()
);

create table if not exists public.ttt_games (
    id uuid primary key default gen_random_uuid(),
    invite_code text unique,
    status text not null default 'waiting'
        check (status in ('waiting', 'active', 'finished', 'cancelled', 'expired')),
    player_x uuid not null references auth.users(id) on delete cascade,
    player_o uuid references auth.users(id) on delete set null,
    current_turn uuid references auth.users(id) on delete set null,
    board text[] not null default array[null,null,null,null,null,null,null,null,null]::text[],
    winner_id uuid references auth.users(id) on delete set null,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    expires_at timestamptz not null default (now() + interval '24 hours'),
    constraint ttt_board_length check (array_length(board, 1) = 9),
    constraint ttt_distinct_players check (player_o is null or player_x <> player_o)
);

create index if not exists ttt_games_player_x_status_idx
    on public.ttt_games(player_x, status, updated_at desc);
create index if not exists ttt_games_player_o_status_idx
    on public.ttt_games(player_o, status, updated_at desc);
create index if not exists ttt_games_waiting_created_idx
    on public.ttt_games(status, created_at)
    where status = 'waiting';

create table if not exists public.ttt_game_moves (
    id bigint generated always as identity primary key,
    game_id uuid not null references public.ttt_games(id) on delete cascade,
    player_id uuid not null references auth.users(id) on delete cascade,
    symbol text not null check (symbol in ('X', 'O')),
    position integer not null check (position between 0 and 8),
    created_at timestamptz not null default now(),
    unique (game_id, position)
);
create index if not exists ttt_game_moves_game_id_idx
    on public.ttt_game_moves(game_id, id);

create table if not exists public.ttt_player_stats (
    user_id uuid primary key references auth.users(id) on delete cascade,
    wins integer not null default 0 check (wins >= 0),
    losses integer not null default 0 check (losses >= 0),
    draws integer not null default 0 check (draws >= 0),
    matches integer not null default 0 check (matches >= 0),
    updated_at timestamptz not null default now()
);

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
        'expires_at', g.expires_at
    )
    from public.ttt_games g
    where g.id = p_game_id;
$$;

create or replace function public.ttt_join_random_match()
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

    -- Serialize all matchmaking/invite transitions, not just queue pairing.
    perform pg_advisory_xact_lock(91421, 1);

    update public.ttt_games set status = 'expired', updated_at = now()
    where status = 'waiting' and expires_at <= now();

    -- Expire old active matches before starting or joining another match.
    update public.ttt_games
    set status = 'expired', updated_at = now()
    where status = 'active' and expires_at <= now();

    select id into v_game_id
    from public.ttt_games
    where status = 'active' and (player_x = v_uid or player_o = v_uid)
    order by updated_at desc limit 1;
    if v_game_id is not null then
        return jsonb_build_object('status', 'matched', 'game', public.ttt_snapshot(v_game_id));
    end if;

    if exists (select 1 from public.ttt_games
               where status = 'waiting' and player_x = v_uid and expires_at > now()) then
        raise exception 'You already have an open invite room';
    end if;

    -- Remove stale queue rows for users who already have an active/invite game.
    delete from public.ttt_matchmaking_queue q
    where exists (select 1 from public.ttt_games g
                  where g.status = 'active'
                    and (g.player_x = q.user_id or g.player_o = q.user_id))
       or exists (select 1 from public.ttt_games g
                  where g.status = 'waiting' and g.player_x = q.user_id
                    and g.expires_at > now());

    delete from public.ttt_matchmaking_queue
    where joined_at < now() - interval '10 minutes';

    if exists (select 1 from public.ttt_matchmaking_queue where user_id = v_uid) then
        return jsonb_build_object('status', 'waiting');
    end if;

    select q.user_id into v_opponent
    from public.ttt_matchmaking_queue q
    where q.user_id <> v_uid
    order by q.joined_at
    limit 1
    for update skip locked;

    if v_opponent is null then
        insert into public.ttt_matchmaking_queue(user_id)
        values (v_uid)
        on conflict (user_id) do update set joined_at = now();
        return jsonb_build_object('status', 'waiting');
    end if;

    delete from public.ttt_matchmaking_queue where user_id in (v_uid, v_opponent);

    if random() < 0.5 then
        insert into public.ttt_games(status, player_x, player_o, current_turn)
        values ('active', v_uid, v_opponent, v_uid)
        returning id into v_game_id;
    else
        insert into public.ttt_games(status, player_x, player_o, current_turn)
        values ('active', v_opponent, v_uid, v_opponent)
        returning id into v_game_id;
    end if;

    return jsonb_build_object('status', 'matched', 'game', public.ttt_snapshot(v_game_id));
end;
$$;

create or replace function public.ttt_cancel_matchmaking()
returns boolean
language plpgsql
security definer
set search_path = public, auth
as $$
declare v_uid uuid := auth.uid();
begin
    if v_uid is null then raise exception 'Authentication required'; end if;
    perform pg_advisory_xact_lock(91421, 1);
    delete from public.ttt_matchmaking_queue where user_id = v_uid;
    return true;
end;
$$;

create or replace function public.ttt_create_invite()
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_uid uuid := auth.uid();
    v_game_id uuid;
    v_existing_game_id uuid;
    v_code text;
begin
    if v_uid is null then raise exception 'Authentication required'; end if;
    perform pg_advisory_xact_lock(91421, 1);

    update public.ttt_games set status = 'expired', updated_at = now()
    where status = 'waiting' and expires_at <= now();

    -- Expire old active matches before starting or joining another match.
    update public.ttt_games
    set status = 'expired', updated_at = now()
    where status = 'active' and expires_at <= now();

    if exists (
        select 1 from public.ttt_games
        where status = 'active' and (player_x = v_uid or player_o = v_uid)
    ) then raise exception 'Finish your active match before creating an invite'; end if;

    -- A user can be in the random queue OR own one waiting invite, never both.
    delete from public.ttt_matchmaking_queue where user_id = v_uid;
    select id into v_existing_game_id from public.ttt_games
    where status = 'waiting' and player_x = v_uid and expires_at > now()
    order by created_at desc limit 1;
    if v_existing_game_id is not null then
        return public.ttt_snapshot(v_existing_game_id);
    end if;

    loop
        v_code := upper(substr(replace(gen_random_uuid()::text, '-', ''), 1, 6));
        exit when not exists (select 1 from public.ttt_games where invite_code = v_code);
    end loop;

    insert into public.ttt_games(status, player_x, invite_code, expires_at)
    values ('waiting', v_uid, v_code, now() + interval '30 minutes')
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


    -- Expire old active matches before starting or joining another match.
    update public.ttt_games
    set status = 'expired', updated_at = now()
    where status = 'active' and expires_at <= now();

    if exists (select 1 from public.ttt_games
               where status = 'active' and (player_x = v_uid or player_o = v_uid)) then
        raise exception 'Finish your active match before joining another game';
    end if;

    select id into v_game_id
    from public.ttt_games
    where invite_code = upper(trim(p_code))
      and status = 'waiting'
      and expires_at > now()
      and player_x <> v_uid
    for update;

    if v_game_id is null then raise exception 'Room code is invalid, expired, or already full'; end if;

    -- Joining an invite removes this user from matchmaking and closes their own
    -- unused invite room, preventing simultaneous pending entry points.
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
    v_lines integer[][] := array[
        array[1,2,3], array[4,5,6], array[7,8,9],
        array[1,4,7], array[2,5,8], array[3,6,9],
        array[1,5,9], array[3,5,7]
    ];
    v_line integer[];
begin
    if v_uid is null then raise exception 'Authentication required'; end if;
    if p_position < 0 or p_position > 8 then raise exception 'Invalid board position'; end if;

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

    v_symbol := case when v_game.player_x = v_uid then 'X' else 'O' end;
    if v_game.board[p_position + 1] is not null then raise exception 'Cell is already occupied'; end if;

    v_game.board[p_position + 1] := v_symbol;
    insert into public.ttt_game_moves(game_id, player_id, symbol, position)
    values (p_game_id, v_uid, v_symbol, p_position);

    foreach v_line slice 1 in array v_lines loop
        if v_game.board[v_line[1]] = v_game.board[v_line[2]]
           and v_game.board[v_line[2]] = v_game.board[v_line[3]]
           and v_game.board[v_line[1]] is not null then
            v_winner_symbol := v_game.board[v_line[1]];
            exit;
        end if;
    end loop;

    if v_winner_symbol is not null then
        v_winner := case when v_winner_symbol = 'X' then v_game.player_x else v_game.player_o end;
        update public.ttt_games
        set board = v_game.board, status = 'finished', winner_id = v_winner,
            current_turn = null, updated_at = now()
        where id = p_game_id;

        insert into public.ttt_player_stats(user_id, wins, losses, matches)
        values (v_winner, 1, 0, 1)
        on conflict (user_id) do update
        set wins = public.ttt_player_stats.wins + 1,
            matches = public.ttt_player_stats.matches + 1,
            updated_at = now();

        insert into public.ttt_player_stats(user_id, wins, losses, matches)
        values (case when v_winner = v_game.player_x then v_game.player_o else v_game.player_x end, 0, 1, 1)
        on conflict (user_id) do update
        set losses = public.ttt_player_stats.losses + 1,
            matches = public.ttt_player_stats.matches + 1,
            updated_at = now();
    elsif array_position(v_game.board, null) is null then
        update public.ttt_games
        set board = v_game.board, status = 'finished', winner_id = null,
            current_turn = null, updated_at = now()
        where id = p_game_id;

        insert into public.ttt_player_stats(user_id, draws, matches)
        values (v_game.player_x, 1, 1), (v_game.player_o, 1, 1)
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

-- Row visibility: only participants can read a game or its moves.
alter table public.ttt_matchmaking_queue enable row level security;
alter table public.ttt_games enable row level security;
alter table public.ttt_game_moves enable row level security;
alter table public.ttt_player_stats enable row level security;

drop policy if exists ttt_queue_read_own on public.ttt_matchmaking_queue;
create policy ttt_queue_read_own on public.ttt_matchmaking_queue
    for select to authenticated using (user_id = auth.uid());

drop policy if exists ttt_games_read_participant on public.ttt_games;
create policy ttt_games_read_participant on public.ttt_games
    for select to authenticated using (player_x = auth.uid() or player_o = auth.uid());

drop policy if exists ttt_moves_read_participant on public.ttt_game_moves;
create policy ttt_moves_read_participant on public.ttt_game_moves
    for select to authenticated using (
        exists (select 1 from public.ttt_games g
                where g.id = game_id and (g.player_x = auth.uid() or g.player_o = auth.uid()))
    );

drop policy if exists ttt_stats_read_own on public.ttt_player_stats;
create policy ttt_stats_read_own on public.ttt_player_stats
    for select to authenticated using (user_id = auth.uid());

revoke all on public.ttt_matchmaking_queue, public.ttt_games,
    public.ttt_game_moves, public.ttt_player_stats from anon, authenticated;
grant select on public.ttt_matchmaking_queue, public.ttt_games,
    public.ttt_game_moves, public.ttt_player_stats to authenticated;

grant execute on function public.ttt_join_random_match() to authenticated;
grant execute on function public.ttt_cancel_matchmaking() to authenticated;
grant execute on function public.ttt_create_invite() to authenticated;
grant execute on function public.ttt_join_invite(text) to authenticated;
grant execute on function public.ttt_get_game(uuid) to authenticated;
grant execute on function public.ttt_make_move(uuid, integer) to authenticated;
revoke all on function public.ttt_snapshot(uuid) from public, anon, authenticated;
revoke all on function public.ttt_join_random_match() from public, anon;
revoke all on function public.ttt_cancel_matchmaking() from public, anon;
revoke all on function public.ttt_create_invite() from public, anon;
revoke all on function public.ttt_join_invite(text) from public, anon;
revoke all on function public.ttt_get_game(uuid) from public, anon;
revoke all on function public.ttt_make_move(uuid, integer) from public, anon;

-- Realtime publication may not exist in local/test Supabase instances.
do $$
begin
    if exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
        begin
            alter publication supabase_realtime add table public.ttt_games;
        exception when duplicate_object then
            null;
        end;
    end if;
end;
$$;

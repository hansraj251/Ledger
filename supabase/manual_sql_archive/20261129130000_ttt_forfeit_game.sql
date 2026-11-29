-- Securely forfeit an active Tic Tac Toe match.
-- The caller can forfeit only their own active match; the other participant wins.

create or replace function public.ttt_forfeit_game(p_game_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_uid uuid := auth.uid();
    v_game public.ttt_games%rowtype;
    v_opponent uuid;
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
            updated_at = now()
        where id = p_game_id;
        return public.ttt_snapshot(p_game_id);
    end if;

    v_opponent := case
        when v_game.player_x = v_uid then v_game.player_o
        else v_game.player_x
    end;

    if v_opponent is null then
        raise exception 'Opponent has not joined this match';
    end if;

    update public.ttt_games
    set status = 'finished',
        winner_id = v_opponent,
        current_turn = null,
        updated_at = now()
    where id = p_game_id;

    insert into public.ttt_player_stats(user_id, wins, losses, matches)
    values (v_opponent, 1, 0, 1)
    on conflict (user_id) do update
    set wins = public.ttt_player_stats.wins + 1,
        matches = public.ttt_player_stats.matches + 1,
        updated_at = now();

    insert into public.ttt_player_stats(user_id, wins, losses, matches)
    values (v_uid, 0, 1, 1)
    on conflict (user_id) do update
    set losses = public.ttt_player_stats.losses + 1,
        matches = public.ttt_player_stats.matches + 1,
        updated_at = now();

    return public.ttt_snapshot(p_game_id);
end;
$$;

revoke all on function public.ttt_forfeit_game(uuid) from public, anon;
grant execute on function public.ttt_forfeit_game(uuid) to authenticated;

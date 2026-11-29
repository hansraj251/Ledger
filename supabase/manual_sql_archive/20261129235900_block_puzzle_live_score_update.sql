-- Fix Block Puzzle live leaderboard score updates.
-- Subsequent score updates for the same (user_id, game_id) now raise the
-- session score. games_played increments only on the first submission.

begin;

create or replace function public.block_puzzle_submit_score(
    p_game_id uuid,
    p_score integer
)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_uid uuid := auth.uid();
    v_previous_best integer := 0;
    v_best integer := 0;
    v_games integer := 0;
    v_inserted integer := 0;
    v_effective_score integer := 0;
begin
    if v_uid is null then
        raise exception 'Authentication required';
    end if;
    if p_game_id is null then
        raise exception 'Game session is required';
    end if;
    if p_score is null or p_score < 1 or p_score > 1000000 then
        raise exception 'Invalid Block Puzzle score';
    end if;
    if not exists (
        select 1 from public.ttt_player_profiles p where p.user_id = v_uid
    ) then
        raise exception 'Set your Ledger Online player name before submitting a score';
    end if;

    select coalesce(s.best_score, 0)
      into v_previous_best
      from public.block_puzzle_player_stats s
     where s.user_id = v_uid;
    v_previous_best := coalesce(v_previous_best, 0);

    insert into public.block_puzzle_submissions(user_id, game_id, score)
    values (v_uid, p_game_id, p_score)
    on conflict (user_id, game_id) do nothing;
    get diagnostics v_inserted = row_count;

    if v_inserted = 1 then
        v_effective_score := p_score;
    else
        update public.block_puzzle_submissions
           set score = greatest(score, p_score)
         where user_id = v_uid
           and game_id = p_game_id
        returning score into v_effective_score;

        if v_effective_score is null then
            raise exception 'Could not update Block Puzzle game score';
        end if;
    end if;

    insert into public.block_puzzle_player_stats(
        user_id, best_score, games_played, best_score_at, updated_at
    )
    values (
        v_uid,
        v_effective_score,
        case when v_inserted = 1 then 1 else 0 end,
        now(),
        now()
    )
    on conflict (user_id) do update
       set best_score = greatest(
               public.block_puzzle_player_stats.best_score,
               excluded.best_score
           ),
           games_played = public.block_puzzle_player_stats.games_played
               + case when v_inserted = 1 then 1 else 0 end,
           best_score_at = case
               when excluded.best_score > public.block_puzzle_player_stats.best_score
                   then now()
               else public.block_puzzle_player_stats.best_score_at
           end,
           updated_at = now();

    select s.best_score, s.games_played
      into v_best, v_games
      from public.block_puzzle_player_stats s
     where s.user_id = v_uid;

    return jsonb_build_object(
        'best_score', coalesce(v_best, 0),
        'games_played', coalesce(v_games, 0),
        'is_new_best', coalesce(v_best, 0) > v_previous_best
    );
end;
$$;

revoke all on function public.block_puzzle_submit_score(uuid, integer) from public, anon;
grant execute on function public.block_puzzle_submit_score(uuid, integer) to authenticated;

commit;

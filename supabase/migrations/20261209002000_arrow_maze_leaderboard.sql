begin;

-- Uses the same public player name entered in Play > Tic Tac Toe profile.
-- Only completed Arrow Maze matches contribute to the leaderboard.
create or replace function public.arrow_maze_get_leaderboard()
returns jsonb
language sql
stable
security definer
set search_path = public, auth
as $$
    with player_results as (
        select m.player_one_id as user_id,
               m.player_one_score as score,
               case when m.winner_id = m.player_one_id then 1 else 0 end as wins,
               case when m.winner_id is null then 1 else 0 end as draws,
               case when m.winner_id is not null and m.winner_id <> m.player_one_id then 1 else 0 end as losses
          from public.arrow_maze_matches m
         where m.status = 'finished' and m.player_two_id is not null
        union all
        select m.player_two_id as user_id,
               m.player_two_score as score,
               case when m.winner_id = m.player_two_id then 1 else 0 end as wins,
               case when m.winner_id is null then 1 else 0 end as draws,
               case when m.winner_id is not null and m.winner_id <> m.player_two_id then 1 else 0 end as losses
          from public.arrow_maze_matches m
         where m.status = 'finished' and m.player_two_id is not null
    ), totals as (
        select user_id, sum(score)::integer as score, sum(wins)::integer as wins,
               sum(losses)::integer as losses, sum(draws)::integer as draws,
               count(*)::integer as matches
          from player_results group by user_id
    ), ranked as (
        select row_number() over (order by t.score desc, t.wins desc, t.matches desc, p.display_name asc)::integer as rank,
               t.user_id, p.display_name, t.score, t.wins, t.losses, t.draws, t.matches
          from totals t join public.ttt_player_profiles p on p.user_id = t.user_id
    )
    select coalesce(jsonb_agg(jsonb_build_object(
        'rank', rank, 'user_id', user_id, 'display_name', display_name,
        'score', score, 'wins', wins, 'losses', losses, 'draws', draws, 'matches', matches
    ) order by rank), '[]'::jsonb)
      from ranked
     where rank <= 100 or user_id = auth.uid();
$$;

revoke all on function public.arrow_maze_get_leaderboard() from public, anon;
grant execute on function public.arrow_maze_get_leaderboard() to authenticated;

commit;

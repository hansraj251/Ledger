-- Align Ledger Block Puzzle: online best-score leaderboard.
-- Player names are reused from the existing Tic Tac Toe profile.
-- Scores are submitted once per game session and the server keeps the best score.

begin;

create table if not exists public.block_puzzle_player_stats (
    user_id uuid primary key references auth.users(id) on delete cascade,
    best_score integer not null default 0 check (best_score >= 0),
    games_played integer not null default 0 check (games_played >= 0),
    best_score_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create table if not exists public.block_puzzle_submissions (
    id bigint generated always as identity primary key,
    user_id uuid not null references auth.users(id) on delete cascade,
    game_id uuid not null,
    score integer not null check (score between 1 and 1000000),
    created_at timestamptz not null default now(),
    constraint block_puzzle_submissions_user_game_unique unique (user_id, game_id)
);

create index if not exists block_puzzle_stats_ranking_idx
    on public.block_puzzle_player_stats (best_score desc, best_score_at asc);

alter table public.block_puzzle_player_stats enable row level security;
alter table public.block_puzzle_submissions enable row level security;

revoke all on public.block_puzzle_player_stats from public, anon, authenticated;
revoke all on public.block_puzzle_submissions from public, anon, authenticated;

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

    select coalesce((
        select s.best_score
          from public.block_puzzle_player_stats s
         where s.user_id = v_uid
    ), 0)
      into v_previous_best;

    insert into public.block_puzzle_submissions(user_id, game_id, score)
    values (v_uid, p_game_id, p_score)
    on conflict (user_id, game_id) do nothing;
    get diagnostics v_inserted = row_count;

    if v_inserted = 1 then
        insert into public.block_puzzle_player_stats(user_id, best_score, games_played, updated_at)
        values (v_uid, p_score, 1, now())
        on conflict (user_id) do update
            set best_score = greatest(public.block_puzzle_player_stats.best_score, excluded.best_score),
                games_played = public.block_puzzle_player_stats.games_played + 1,
                best_score_at = case
                    when excluded.best_score > public.block_puzzle_player_stats.best_score then now()
                    else public.block_puzzle_player_stats.best_score_at
                end,
                updated_at = now();
    end if;

    select s.best_score, s.games_played
      into v_best, v_games
      from public.block_puzzle_player_stats s
     where s.user_id = v_uid;

    return jsonb_build_object(
        'best_score', coalesce(v_best, 0),
        'games_played', coalesce(v_games, 0),
        'is_new_best', v_inserted = 1 and p_score > v_previous_best
    );
end;
$$;

create or replace function public.block_puzzle_get_leaderboard()
returns jsonb
language sql
security definer
set search_path = public, auth
as $$
    with ranked as (
        select
            p.user_id,
            p.display_name,
            s.best_score,
            s.games_played,
            row_number() over (
                order by s.best_score desc, s.best_score_at asc, p.display_name asc
            )::integer as rank
        from public.ttt_player_profiles p
        join public.block_puzzle_player_stats s on s.user_id = p.user_id
    )
    select coalesce(
        jsonb_agg(
            jsonb_build_object(
                'rank', ranked.rank,
                'user_id', ranked.user_id,
                'display_name', ranked.display_name,
                'best_score', ranked.best_score,
                'games_played', ranked.games_played
            ) order by ranked.rank
        ),
        '[]'::jsonb
    )
    from ranked
    where ranked.rank <= 100 or ranked.user_id = auth.uid();
$$;

revoke all on function public.block_puzzle_submit_score(uuid, integer) from public, anon;
grant execute on function public.block_puzzle_submit_score(uuid, integer) to authenticated;
revoke all on function public.block_puzzle_get_leaderboard() from public, anon;
grant execute on function public.block_puzzle_get_leaderboard() to authenticated;

commit;

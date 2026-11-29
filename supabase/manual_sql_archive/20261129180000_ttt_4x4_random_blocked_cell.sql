-- Tic Tac Toe 4x4: reserve one random inner cell as blocked.
-- Candidate positions are zero-based: 5, 6, 9, 10.
-- The marker is stored in board[] so existing move validation and
-- last-empty-cell auto-fill naturally treat it as occupied.

begin;

alter table public.ttt_games
    add column if not exists blocked_position integer;

do $constraint$
begin
    if not exists (
        select 1
        from pg_constraint
        where conrelid = 'public.ttt_games'::regclass
          and conname = 'ttt_games_blocked_position_check'
    ) then
        alter table public.ttt_games
            add constraint ttt_games_blocked_position_check
            check (
                blocked_position is null
                or (board_size = 4 and blocked_position in (5, 6, 9, 10))
            );
    end if;
end;
$constraint$;

create or replace function public.ttt_assign_random_blocked_cell()
returns trigger
language plpgsql
set search_path to 'public'
as $function$
declare
    v_should_assign boolean := false;
    v_position integer;
begin
    if tg_op = 'INSERT' then
        v_should_assign := new.board_size = 4
            and new.status in ('active', 'waiting')
            and new.blocked_position is null;
    else
        -- Backfill/prepare a waiting invite that predates this migration.
        -- Never alter an already-running active match.
        v_should_assign := new.board_size = 4
            and new.status = 'waiting'
            and old.status = 'waiting'
            and new.blocked_position is null;
    end if;

    if v_should_assign then
        -- New 4x4 games must have exactly 16 board slots.
        if coalesce(array_length(new.board, 1), 0) <> 16 then
            new.board := array_fill(null::text, array[16]);
        end if;

        select candidate.position
        into v_position
        from unnest(array[5, 6, 9, 10]) as candidate(position)
        where new.board[candidate.position + 1] is null
        order by random()
        limit 1;

        if v_position is null then
            raise exception 'Unable to choose a free inner blocked cell for this 4x4 game';
        end if;

        new.blocked_position := v_position;
        new.board[v_position + 1] := 'BLOCKED';
    end if;

    return new;
end;
$function$;

drop trigger if exists trg_ttt_assign_random_blocked_cell on public.ttt_games;

create trigger trg_ttt_assign_random_blocked_cell
before insert or update on public.ttt_games
for each row
execute function public.ttt_assign_random_blocked_cell();

-- Existing waiting 4x4 invite rooms get their blocked cell now.
-- Active matches are intentionally left unchanged.
update public.ttt_games
set board = board
where board_size = 4
  and status = 'waiting'
  and blocked_position is null;

commit;

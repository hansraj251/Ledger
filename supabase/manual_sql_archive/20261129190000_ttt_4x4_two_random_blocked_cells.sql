-- Tic Tac Toe 4x4: reserve TWO random inner cells as blocked.
-- Candidate positions are zero-based: 5, 6, 9, 10.
-- Replaces the earlier one-block trigger. Existing active games are untouched.

begin;

alter table public.ttt_games
    add column if not exists blocked_positions integer[];

do $constraint$
begin
    if not exists (
        select 1
        from pg_constraint
        where conrelid = 'public.ttt_games'::regclass
          and conname = 'ttt_games_blocked_positions_check'
    ) then
        alter table public.ttt_games
            add constraint ttt_games_blocked_positions_check
            check (
                blocked_positions is null
                or (
                    board_size = 4
                    and cardinality(blocked_positions) = 2
                    and blocked_positions <@ array[5, 6, 9, 10]::integer[]
                    and blocked_positions[1] <> blocked_positions[2]
                )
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
    v_positions integer[];
    v_old_block integer;
begin
    if tg_op = 'INSERT' then
        v_should_assign := new.board_size = 4
            and new.status in ('active', 'waiting')
            and new.blocked_positions is null;
    else
        -- Only waiting rooms can be changed; never rewrite an active match.
        v_should_assign := new.board_size = 4
            and new.status = 'waiting'
            and old.status = 'waiting'
            and new.blocked_positions is null;
    end if;

    if v_should_assign then
        if coalesce(array_length(new.board, 1), 0) <> 16 then
            new.board := array_fill(null::text, array[16]);
        end if;

        -- Remove the single blocked cell made by the previous migration,
        -- so the two new positions are selected from all four inner cells.
        v_old_block := new.blocked_position;
        if v_old_block is not null
           and v_old_block between 0 and 15
           and new.board[v_old_block + 1] = 'BLOCKED' then
            new.board[v_old_block + 1] := null;
        end if;

        select array_agg(p.position order by p.random_key)
        into v_positions
        from (
            select candidate.position, random() as random_key
            from unnest(array[5, 6, 9, 10]) as candidate(position)
            where new.board[candidate.position + 1] is null
            order by random_key
            limit 2
        ) as p;

        if coalesce(cardinality(v_positions), 0) <> 2 then
            raise exception 'Unable to choose two free inner blocked cells for this 4x4 game';
        end if;

        new.blocked_positions := v_positions;
        new.blocked_position := v_positions[1];

        new.board[v_positions[1] + 1] := 'BLOCKED';
        new.board[v_positions[2] + 1] := 'BLOCKED';
    end if;

    return new;
end;
$function$;

drop trigger if exists trg_ttt_assign_random_blocked_cell on public.ttt_games;
create trigger trg_ttt_assign_random_blocked_cell
before insert or update on public.ttt_games
for each row
execute function public.ttt_assign_random_blocked_cell();

-- Reassign waiting 4x4 rooms so they receive two random blocked cells.
-- Running this update does not modify already active matches.
update public.ttt_games
set board = board
where board_size = 4
  and status = 'waiting'
  and blocked_positions is null;

commit;

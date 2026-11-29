-- Allow an authenticated invite owner to close their own waiting room.
create or replace function public.ttt_cancel_invite(p_game_id uuid)
returns boolean
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_uid uuid := auth.uid();
begin
    if v_uid is null then
        raise exception 'Authentication required';
    end if;

    perform pg_advisory_xact_lock(91421, 1);

    update public.ttt_games
    set status = 'cancelled', updated_at = now()
    where id = p_game_id
      and player_x = v_uid
      and status = 'waiting';

    if not found then
        raise exception 'Invite room not found, already joined, or not owned by you';
    end if;

    return true;
end;
$$;

revoke all on function public.ttt_cancel_invite(uuid) from public, anon;
grant execute on function public.ttt_cancel_invite(uuid) to authenticated;

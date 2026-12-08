-- Treat stale taps on an arrow already removed by the other player as a no-op.
-- The row lock serializes concurrent moves; the second caller receives the latest board.
BEGIN;

create or replace function public.arrow_maze_make_move(p_match_id uuid,p_arrow_id integer)
returns jsonb language plpgsql security definer set search_path=public,auth
as $$
declare
 m public.arrow_maze_matches%rowtype;
 a jsonb; other jsonb; v_row integer; v_col integer; v_dir text;
 v_dr integer; v_dc integer; rr integer; cc integer; blocked boolean := false;
 v_board jsonb; v_score integer := 10; v_uid uuid := auth.uid();
 v_count integer;
begin
 if v_uid is null then raise exception 'Authentication required'; end if;
 select * into m from public.arrow_maze_matches where id=p_match_id for update;
 if not found or m.status<>'active' or (m.player_one_id<>v_uid and m.player_two_id<>v_uid) then
   raise exception 'Match is not active or access denied';
 end if;
 select value into a from jsonb_array_elements(m.board) where (value->>'id')::integer=p_arrow_id;
 if a is null then
   -- Another player may have cleared this arrow after this client rendered its board.
   -- Return the latest authoritative snapshot without scoring or surfacing an error.
   return public.arrow_maze_snapshot(p_match_id);
 end if;
 v_row := (a->>'row')::integer; v_col := (a->>'column')::integer; v_dir := a->>'direction';
 v_dr := case v_dir when 'UP' then -1 when 'DOWN' then 1 else 0 end;
 v_dc := case v_dir when 'LEFT' then -1 when 'RIGHT' then 1 else 0 end;
 rr := v_row+v_dr; cc := v_col+v_dc;
 while rr between 0 and 9 and cc between 0 and 6 loop
   select exists(select 1 from jsonb_array_elements(m.board) x
     where (x->>'id')::integer<>p_arrow_id
       and (x->>'row')::integer=rr and (x->>'column')::integer=cc) into blocked;
   if blocked then exit; end if;
   rr := rr+v_dr; cc := cc+v_dc;
 end loop;

 if blocked then
   v_dir := case v_dir when 'UP' then 'DOWN' when 'DOWN' then 'UP'
                       when 'LEFT' then 'RIGHT' else 'LEFT' end;
   select coalesce(jsonb_agg(case when (x->>'id')::integer=p_arrow_id
      then jsonb_set(x,'{direction}',to_jsonb(v_dir)) else x end order by (x->>'id')::integer),'[]'::jsonb)
      into v_board from jsonb_array_elements(m.board) x;
   if v_uid=m.player_one_id then
     update public.arrow_maze_matches set board=v_board,
       player_one_score=greatest(0,player_one_score-5),player_one_blocked=player_one_blocked+1,updated_at=now()
       where id=p_match_id;
   else
     update public.arrow_maze_matches set board=v_board,
       player_two_score=greatest(0,player_two_score-5),player_two_blocked=player_two_blocked+1,updated_at=now()
       where id=p_match_id;
   end if;
 else
   select coalesce(jsonb_agg(x order by (x->>'id')::integer),'[]'::jsonb)
     into v_board from jsonb_array_elements(m.board) x where (x->>'id')::integer<>p_arrow_id;
   if v_uid=m.player_one_id then
     update public.arrow_maze_matches set board=v_board,player_one_score=player_one_score+10,
       player_one_cleared=player_one_cleared+1,updated_at=now() where id=p_match_id;
   else
     update public.arrow_maze_matches set board=v_board,player_two_score=player_two_score+10,
       player_two_cleared=player_two_cleared+1,updated_at=now() where id=p_match_id;
   end if;
 end if;
 select jsonb_array_length(board) into v_count from public.arrow_maze_matches where id=p_match_id;
 if v_count=0 then
   update public.arrow_maze_matches set status='finished',
     winner_id=case when player_one_score>player_two_score then player_one_id
                    when player_two_score>player_one_score then player_two_id else null end,
     updated_at=now() where id=p_match_id;
 end if;
 return public.arrow_maze_snapshot(p_match_id);
end;
$$;


REVOKE ALL ON FUNCTION public.arrow_maze_make_move(uuid, integer) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.arrow_maze_make_move(uuid, integer) TO authenticated;

COMMIT;

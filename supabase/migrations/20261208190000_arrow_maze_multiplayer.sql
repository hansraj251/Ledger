
begin;

create table if not exists public.arrow_maze_matches (
    id uuid primary key default gen_random_uuid(),
    invite_code text not null unique,
    status text not null default 'waiting'
        check (status in ('waiting','active','finished','cancelled','expired')),
    player_one_id uuid not null references auth.users(id) on delete cascade,
    player_two_id uuid references auth.users(id) on delete set null,
    board jsonb not null,
    player_one_score integer not null default 0 check (player_one_score >= 0),
    player_two_score integer not null default 0 check (player_two_score >= 0),
    player_one_cleared integer not null default 0 check (player_one_cleared >= 0),
    player_two_cleared integer not null default 0 check (player_two_cleared >= 0),
    player_one_blocked integer not null default 0 check (player_one_blocked >= 0),
    player_two_blocked integer not null default 0 check (player_two_blocked >= 0),
    winner_id uuid references auth.users(id) on delete set null,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    expires_at timestamptz not null default now() + interval '30 minutes',
    constraint arrow_maze_distinct_players check (player_two_id is null or player_two_id <> player_one_id),
    constraint arrow_maze_board_shape check (jsonb_typeof(board) = 'array' and jsonb_array_length(board) <= 70)
);

create index if not exists arrow_maze_player_one_idx
    on public.arrow_maze_matches(player_one_id, status, updated_at desc);
create index if not exists arrow_maze_player_two_idx
    on public.arrow_maze_matches(player_two_id, status, updated_at desc);

alter table public.arrow_maze_matches enable row level security;
revoke all on public.arrow_maze_matches from public, anon, authenticated;
-- All access is through participant-checked SECURITY DEFINER RPCs.

create or replace function public.arrow_maze_make_board()
returns jsonb language plpgsql immutable security definer set search_path=public,auth
as $$
declare
  v_board jsonb := '[]'::jsonb;
  r integer; c integer; v_dir text;
begin
  -- Full 10x7 board: alternating row directions. Every row is independently
  -- clearable from its outward edge; there are exactly 70 arrows and no holes.
  for r in 0..9 loop
    v_dir := case when mod(r,2)=0 then 'RIGHT' else 'LEFT' end;
    for c in 0..6 loop
      v_board := v_board || jsonb_build_array(jsonb_build_object(
        'id', r*7+c+1, 'row', r, 'column', c, 'direction', v_dir
      ));
    end loop;
  end loop;
  return v_board;
end;
$$;

create or replace function public.arrow_maze_snapshot(p_match_id uuid)
returns jsonb language sql stable security definer set search_path=public,auth
as $$
 select jsonb_build_object(
   'id',m.id,'invite_code',m.invite_code,'status',m.status,
   'player_one_id',m.player_one_id,'player_two_id',m.player_two_id,
   'my_player_id',auth.uid(),'board',m.board,
   'player_one_score',m.player_one_score,'player_two_score',m.player_two_score,
   'player_one_cleared',m.player_one_cleared,'player_two_cleared',m.player_two_cleared,
   'player_one_blocked',m.player_one_blocked,'player_two_blocked',m.player_two_blocked,
   'winner_id',m.winner_id,'updated_at',m.updated_at
 )
 from public.arrow_maze_matches m
 where m.id=p_match_id and (m.player_one_id=auth.uid() or m.player_two_id=auth.uid());
$$;

create or replace function public.arrow_maze_create_room()
returns jsonb language plpgsql security definer set search_path=public,auth
as $$
declare v_id uuid; v_code text;
begin
 if auth.uid() is null then raise exception 'Authentication required'; end if;
 v_code := upper(substr(encode(gen_random_bytes(8),'hex'),1,6));
 insert into public.arrow_maze_matches(invite_code,player_one_id,board)
 values(v_code,auth.uid(),public.arrow_maze_make_board())
 returning id into v_id;
 return public.arrow_maze_snapshot(v_id);
end;
$$;

create or replace function public.arrow_maze_join_room(p_code text)
returns jsonb language plpgsql security definer set search_path=public,auth
as $$
declare v_id uuid;
begin
 if auth.uid() is null then raise exception 'Authentication required'; end if;
 select id into v_id from public.arrow_maze_matches
 where invite_code=upper(trim(p_code)) and status='waiting' and expires_at>now()
 for update;
 if v_id is null then raise exception 'Room not found or no longer available'; end if;
 update public.arrow_maze_matches set player_two_id=auth.uid(),status='active',
   updated_at=now(),expires_at=now()+interval '2 hours'
 where id=v_id and player_one_id<>auth.uid() and player_two_id is null;
 if not found then raise exception 'This room cannot be joined'; end if;
 return public.arrow_maze_snapshot(v_id);
end;
$$;

create or replace function public.arrow_maze_get_match(p_match_id uuid)
returns jsonb language plpgsql stable security definer set search_path=public,auth
as $$
declare v_result jsonb;
begin
 if auth.uid() is null then raise exception 'Authentication required'; end if;
 select public.arrow_maze_snapshot(p_match_id) into v_result;
 if v_result is null then raise exception 'Match not found or access denied'; end if;
 return v_result;
end;
$$;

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
 if a is null then raise exception 'Arrow already cleared or invalid'; end if;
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

revoke all on function public.arrow_maze_create_room() from public, anon;
revoke all on function public.arrow_maze_join_room(text) from public, anon;
revoke all on function public.arrow_maze_get_match(uuid) from public, anon;
revoke all on function public.arrow_maze_make_move(uuid,integer) from public, anon;

revoke all on function public.arrow_maze_snapshot(uuid) from public, anon;
revoke all on function public.arrow_maze_make_board() from public, anon;

grant execute on function public.arrow_maze_create_room() to authenticated;
grant execute on function public.arrow_maze_join_room(text) to authenticated;
grant execute on function public.arrow_maze_get_match(uuid) to authenticated;
grant execute on function public.arrow_maze_make_move(uuid,integer) to authenticated;

commit;

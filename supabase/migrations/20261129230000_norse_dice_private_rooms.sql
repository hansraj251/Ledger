-- Norse Dice Arena: secure Private Room multiplayer foundation.
-- All dice are generated and retained server-side. A player can read only
-- their own unrevealed dice through the participant-scoped RPC snapshot.
-- Both selections are revealed only after both players submit.

begin;

create table if not exists public.norse_dice_matches (
    id uuid primary key default gen_random_uuid(),
    invite_code text not null unique,
    status text not null default 'waiting'
        check (status in ('waiting', 'active', 'finished', 'cancelled', 'expired')),
    player_one_id uuid not null references auth.users(id) on delete cascade,
    player_two_id uuid references auth.users(id) on delete set null,
    current_round integer not null default 1 check (current_round >= 1),
    player_one_health integer not null default 18 check (player_one_health between 0 and 18),
    player_two_health integer not null default 18 check (player_two_health between 0 and 18),
    player_one_favor integer not null default 0 check (player_one_favor between 0 and 8),
    player_two_favor integer not null default 0 check (player_two_favor between 0 and 8),
    winner_id uuid references auth.users(id) on delete set null,
    last_resolution jsonb,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    expires_at timestamptz not null default (now() + interval '30 minutes'),
    constraint norse_dice_distinct_players
        check (player_two_id is null or player_one_id <> player_two_id)
);

create index if not exists norse_dice_matches_player_one_status_idx
    on public.norse_dice_matches(player_one_id, status, updated_at desc);
create index if not exists norse_dice_matches_player_two_status_idx
    on public.norse_dice_matches(player_two_id, status, updated_at desc);
create index if not exists norse_dice_matches_waiting_code_idx
    on public.norse_dice_matches(invite_code)
    where status = 'waiting';

create table if not exists public.norse_dice_round_players (
    match_id uuid not null references public.norse_dice_matches(id) on delete cascade,
    round_number integer not null check (round_number >= 1),
    player_id uuid not null references auth.users(id) on delete cascade,
    dice jsonb not null check (
        jsonb_typeof(dice) = 'array'
        and jsonb_array_length(dice) = 5
    ),
    locked_indices integer[] not null default '{}'::integer[],
    rerolls_used integer not null default 0 check (rerolls_used between 0 and 2),
    finalized boolean not null default false,
    submission_error text,
    ability text not null default 'NONE'
        check (ability in ('NONE', 'STONEWALL', 'STORM_VOLLEY', 'RAVENS_BARGAIN', 'HEARTH_RENEWAL')),
    submitted_at timestamptz,
    created_at timestamptz not null default now(),
    primary key (match_id, round_number, player_id)
);

-- Keep the migration safe if this table was created during an earlier test run.
alter table public.norse_dice_round_players
    add column if not exists submission_error text;

create index if not exists norse_dice_round_players_player_idx
    on public.norse_dice_round_players(player_id, match_id, round_number);

alter table public.norse_dice_matches enable row level security;
alter table public.norse_dice_round_players enable row level security;

drop policy if exists norse_dice_matches_read_participant on public.norse_dice_matches;
create policy norse_dice_matches_read_participant
    on public.norse_dice_matches
    for select to authenticated
    using (player_one_id = auth.uid() or player_two_id = auth.uid());

-- Intentionally no SELECT policy and no table grants for round_players.
-- Private dice can only be returned by norse_dice_get_match().

revoke all on public.norse_dice_matches, public.norse_dice_round_players
    from public, anon, authenticated;
grant select on public.norse_dice_matches to authenticated;

create or replace function public.norse_dice_roll_five()
returns jsonb
language plpgsql
volatile
security definer
set search_path = public, auth
as $$
declare
    v_faces text[] := array['BLADE', 'ARROW', 'GUARD', 'WARD', 'RAIDER', 'RUNE'];
    v_dice jsonb := '[]'::jsonb;
    v_index integer;
begin
    for v_index in 1..5 loop
        v_dice := v_dice || jsonb_build_array(
            v_faces[1 + floor(random() * array_length(v_faces, 1))::integer]
        );
    end loop;
    return v_dice;
end;
$$;

create or replace function public.norse_dice_count(p_dice jsonb, p_symbol text)
returns integer
language sql
immutable
security definer
set search_path = public, auth
as $$
    select count(*)::integer
    from jsonb_array_elements_text(p_dice) as face(value)
    where face.value = p_symbol;
$$;

create or replace function public.norse_dice_snapshot(p_match_id uuid)
returns jsonb
language sql
stable
security definer
set search_path = public, auth
as $$
    select jsonb_build_object(
        'id', m.id,
        'invite_code', m.invite_code,
        'status', m.status,
        'player_one_id', m.player_one_id,
        'player_two_id', m.player_two_id,
        'my_player_id', auth.uid(),
        'current_round', m.current_round,
        'player_one_health', m.player_one_health,
        'player_two_health', m.player_two_health,
        'player_one_favor', m.player_one_favor,
        'player_two_favor', m.player_two_favor,
        'winner_id', m.winner_id,
        'expires_at', m.expires_at,
        'my_dice', (
            select rp.dice from public.norse_dice_round_players rp
            where rp.match_id = m.id
              and rp.round_number = m.current_round
              and rp.player_id = auth.uid()
        ),
        'my_locked_indices', coalesce((
            select to_jsonb(rp.locked_indices)
            from public.norse_dice_round_players rp
            where rp.match_id = m.id
              and rp.round_number = m.current_round
              and rp.player_id = auth.uid()
        ), '[]'::jsonb),
        'my_rerolls_used', coalesce((
            select rp.rerolls_used
            from public.norse_dice_round_players rp
            where rp.match_id = m.id
              and rp.round_number = m.current_round
              and rp.player_id = auth.uid()
        ), 0),
        'my_finalized', coalesce((
            select rp.finalized
            from public.norse_dice_round_players rp
            where rp.match_id = m.id
              and rp.round_number = m.current_round
              and rp.player_id = auth.uid()
        ), false),
        'my_submission_error', (
            select rp.submission_error
            from public.norse_dice_round_players rp
            where rp.match_id = m.id
              and rp.round_number = m.current_round
              and rp.player_id = auth.uid()
        ),
        'opponent_finalized', coalesce((
            select rp.finalized
            from public.norse_dice_round_players rp
            where rp.match_id = m.id
              and rp.round_number = m.current_round
              and rp.player_id <> auth.uid()
        ), false),
        'opponent_dice', case
            when coalesce((
                select rp.finalized from public.norse_dice_round_players rp
                where rp.match_id = m.id
                  and rp.round_number = m.current_round
                  and rp.player_id = auth.uid()
            ), false)
            and coalesce((
                select rp.finalized from public.norse_dice_round_players rp
                where rp.match_id = m.id
                  and rp.round_number = m.current_round
                  and rp.player_id <> auth.uid()
            ), false)
            then (
                select rp.dice from public.norse_dice_round_players rp
                where rp.match_id = m.id
                  and rp.round_number = m.current_round
                  and rp.player_id <> auth.uid()
            )
            else null
        end,
        'my_ability', (
            select rp.ability from public.norse_dice_round_players rp
            where rp.match_id = m.id
              and rp.round_number = m.current_round
              and rp.player_id = auth.uid()
        ),
        'opponent_ability', case
            when coalesce((
                select rp.finalized from public.norse_dice_round_players rp
                where rp.match_id = m.id
                  and rp.round_number = m.current_round
                  and rp.player_id = auth.uid()
            ), false)
            and coalesce((
                select rp.finalized from public.norse_dice_round_players rp
                where rp.match_id = m.id
                  and rp.round_number = m.current_round
                  and rp.player_id <> auth.uid()
            ), false)
            then (
                select rp.ability from public.norse_dice_round_players rp
                where rp.match_id = m.id
                  and rp.round_number = m.current_round
                  and rp.player_id <> auth.uid()
            )
            else null
        end,
        'last_resolution', m.last_resolution,
        'created_at', m.created_at,
        'updated_at', m.updated_at
    )
    from public.norse_dice_matches m
    where m.id = p_match_id
      and (m.player_one_id = auth.uid() or m.player_two_id = auth.uid());
$$;

create or replace function public.norse_dice_resolve_if_ready(p_match_id uuid)
returns void
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_match public.norse_dice_matches%rowtype;
    v_p1 public.norse_dice_round_players%rowtype;
    v_p2 public.norse_dice_round_players%rowtype;

    v_p1_runes integer;
    v_p2_runes integer;
    v_p1_raiders integer;
    v_p2_raiders integer;
    v_p1_raider_steal integer;
    v_p2_raider_steal integer;
    v_p1_after_passive integer;
    v_p2_after_passive integer;
    v_p1_cost integer;
    v_p2_cost integer;
    v_p1_after_cost integer;
    v_p2_after_cost integer;
    v_p1_raven_steal integer;
    v_p2_raven_steal integer;
    v_p1_final_favor integer;
    v_p2_final_favor integer;

    v_p1_blade integer;
    v_p1_arrow integer;
    v_p1_guard integer;
    v_p1_ward integer;
    v_p2_blade integer;
    v_p2_arrow integer;
    v_p2_guard integer;
    v_p2_ward integer;
    v_p1_damage integer;
    v_p2_damage integer;
    v_p1_healing integer;
    v_p2_healing integer;
    v_p1_health integer;
    v_p2_health integer;
    v_outcome text;
    v_winner uuid;
    v_resolution jsonb;
begin
    select * into v_match
    from public.norse_dice_matches
    where id = p_match_id
    for update;

    if not found or v_match.status <> 'active' then
        return;
    end if;

    select * into v_p1
    from public.norse_dice_round_players
    where match_id = p_match_id
      and round_number = v_match.current_round
      and player_id = v_match.player_one_id
    for update;

    if not found then
        return;
    end if;

    select * into v_p2
    from public.norse_dice_round_players
    where match_id = p_match_id
      and round_number = v_match.current_round
      and player_id = v_match.player_two_id
    for update;

    if not found or not v_p1.finalized or not v_p2.finalized then
        return;
    end if;

    v_p1_runes := public.norse_dice_count(v_p1.dice, 'RUNE');
    v_p2_runes := public.norse_dice_count(v_p2.dice, 'RUNE');
    v_p1_raiders := public.norse_dice_count(v_p1.dice, 'RAIDER');
    v_p2_raiders := public.norse_dice_count(v_p2.dice, 'RAIDER');

    -- Raider steals use favor held before this round's Rune income.
    v_p1_raider_steal := least(v_p1_raiders, v_match.player_two_favor);
    v_p2_raider_steal := least(v_p2_raiders, v_match.player_one_favor);

    v_p1_after_passive := least(8, greatest(0,
        v_match.player_one_favor - v_p2_raider_steal + v_p1_runes + v_p1_raider_steal
    ));
    v_p2_after_passive := least(8, greatest(0,
        v_match.player_two_favor - v_p1_raider_steal + v_p2_runes + v_p2_raider_steal
    ));

    v_p1_cost := case v_p1.ability
        when 'STONEWALL' then 3
        when 'STORM_VOLLEY' then 4
        when 'RAVENS_BARGAIN' then 3
        when 'HEARTH_RENEWAL' then 4
        else 0 end;
    v_p2_cost := case v_p2.ability
        when 'STONEWALL' then 3
        when 'STORM_VOLLEY' then 4
        when 'RAVENS_BARGAIN' then 3
        when 'HEARTH_RENEWAL' then 4
        else 0 end;

    -- Do not strand either player in a finalized state when their selected
    -- ability is unaffordable after the opponent's hidden dice are accounted for.
    -- Reopen only the invalid selection; the other player's valid submission
    -- remains locked until the invalid player chooses another ability.
    if v_p1_after_passive < v_p1_cost then
        update public.norse_dice_round_players
        set finalized = false,
            submission_error = 'Your selected God Favor is not affordable after this round''s Rune and Raider effects.'
        where match_id = p_match_id
          and round_number = v_match.current_round
          and player_id = v_match.player_one_id;
    end if;
    if v_p2_after_passive < v_p2_cost then
        update public.norse_dice_round_players
        set finalized = false,
            submission_error = 'Your selected God Favor is not affordable after this round''s Rune and Raider effects.'
        where match_id = p_match_id
          and round_number = v_match.current_round
          and player_id = v_match.player_two_id;
    end if;
    if v_p1_after_passive < v_p1_cost or v_p2_after_passive < v_p2_cost then
        return;
    end if;

    v_p1_after_cost := v_p1_after_passive - v_p1_cost;
    v_p2_after_cost := v_p2_after_passive - v_p2_cost;

    -- Simultaneous Raven steals are calculated from the same post-cost snapshot.
    v_p1_raven_steal := case when v_p1.ability = 'RAVENS_BARGAIN'
        then least(2, v_p2_after_cost) else 0 end;
    v_p2_raven_steal := case when v_p2.ability = 'RAVENS_BARGAIN'
        then least(2, v_p1_after_cost) else 0 end;

    v_p1_final_favor := least(8, greatest(0,
        v_p1_after_cost - v_p2_raven_steal + v_p1_raven_steal
    ));
    v_p2_final_favor := least(8, greatest(0,
        v_p2_after_cost - v_p1_raven_steal + v_p2_raven_steal
    ));

    v_p1_blade := public.norse_dice_count(v_p1.dice, 'BLADE');
    v_p1_arrow := public.norse_dice_count(v_p1.dice, 'ARROW')
        + case when v_p1.ability = 'STORM_VOLLEY' then 2 else 0 end;
    v_p1_guard := public.norse_dice_count(v_p1.dice, 'GUARD')
        + case when v_p1.ability = 'STONEWALL' then 2 else 0 end;
    v_p1_ward := public.norse_dice_count(v_p1.dice, 'WARD');

    v_p2_blade := public.norse_dice_count(v_p2.dice, 'BLADE');
    v_p2_arrow := public.norse_dice_count(v_p2.dice, 'ARROW')
        + case when v_p2.ability = 'STORM_VOLLEY' then 2 else 0 end;
    v_p2_guard := public.norse_dice_count(v_p2.dice, 'GUARD')
        + case when v_p2.ability = 'STONEWALL' then 2 else 0 end;
    v_p2_ward := public.norse_dice_count(v_p2.dice, 'WARD');

    v_p1_damage := greatest(0, v_p2_blade - v_p1_guard)
        + greatest(0, v_p2_arrow - v_p1_ward);
    v_p2_damage := greatest(0, v_p1_blade - v_p2_guard)
        + greatest(0, v_p1_arrow - v_p2_ward);

    v_p1_healing := case when v_p1.ability = 'HEARTH_RENEWAL'
        then least(2, 18 - v_match.player_one_health) else 0 end;
    v_p2_healing := case when v_p2.ability = 'HEARTH_RENEWAL'
        then least(2, 18 - v_match.player_two_health) else 0 end;

    v_p1_health := greatest(0, v_match.player_one_health + v_p1_healing - v_p1_damage);
    v_p2_health := greatest(0, v_match.player_two_health + v_p2_healing - v_p2_damage);

    v_outcome := case
        when v_p1_health = 0 and v_p2_health = 0 then 'draw'
        when v_p2_health = 0 then 'player_one_won'
        when v_p1_health = 0 then 'player_two_won'
        else 'ongoing'
    end;

    v_winner := case
        when v_outcome = 'player_one_won' then v_match.player_one_id
        when v_outcome = 'player_two_won' then v_match.player_two_id
        else null end;

    v_resolution := jsonb_build_object(
        'round_number', v_match.current_round,
        'outcome', v_outcome,
        'player_one', jsonb_build_object(
            'dice', v_p1.dice,
            'ability', v_p1.ability,
            'rune_favor_earned', v_p1_runes,
            'raider_favor_stolen', v_p1_raider_steal,
            'favor_after_passive', v_p1_after_passive,
            'favor_spent', v_p1_cost,
            'raven_favor_stolen', v_p1_raven_steal,
            'final_favor', v_p1_final_favor,
            'damage_received', v_p1_damage,
            'healing_applied', v_p1_healing,
            'final_health', v_p1_health
        ),
        'player_two', jsonb_build_object(
            'dice', v_p2.dice,
            'ability', v_p2.ability,
            'rune_favor_earned', v_p2_runes,
            'raider_favor_stolen', v_p2_raider_steal,
            'favor_after_passive', v_p2_after_passive,
            'favor_spent', v_p2_cost,
            'raven_favor_stolen', v_p2_raven_steal,
            'final_favor', v_p2_final_favor,
            'damage_received', v_p2_damage,
            'healing_applied', v_p2_healing,
            'final_health', v_p2_health
        )
    );

    update public.norse_dice_matches
    set player_one_health = v_p1_health,
        player_two_health = v_p2_health,
        player_one_favor = v_p1_final_favor,
        player_two_favor = v_p2_final_favor,
        last_resolution = v_resolution,
        status = case when v_outcome = 'ongoing' then 'active' else 'finished' end,
        winner_id = v_winner,
        current_round = case when v_outcome = 'ongoing'
            then current_round + 1 else current_round end,
        expires_at = case when v_outcome = 'ongoing'
            then now() + interval '24 hours' else expires_at end,
        updated_at = now()
    where id = p_match_id;

    if v_outcome = 'ongoing' then
        insert into public.norse_dice_round_players(
            match_id, round_number, player_id, dice
        )
        values
            (p_match_id, v_match.current_round + 1, v_match.player_one_id, public.norse_dice_roll_five()),
            (p_match_id, v_match.current_round + 1, v_match.player_two_id, public.norse_dice_roll_five());
    end if;
end;
$$;

create or replace function public.norse_dice_create_room()
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_uid uuid := auth.uid();
    v_match_id uuid;
    v_code text;
begin
    if v_uid is null then raise exception 'Authentication required'; end if;
    perform pg_advisory_xact_lock(91422, 1);

    update public.norse_dice_matches
    set status = 'expired', updated_at = now()
    where status in ('waiting', 'active') and expires_at <= now();

    if exists (
        select 1 from public.norse_dice_matches
        where status in ('waiting', 'active')
          and (player_one_id = v_uid or player_two_id = v_uid)
    ) then
        raise exception 'You already have an open or active Norse Dice match';
    end if;

    loop
        v_code := upper(substr(replace(gen_random_uuid()::text, '-', ''), 1, 6));
        exit when not exists (
            select 1 from public.norse_dice_matches where invite_code = v_code
        );
    end loop;

    insert into public.norse_dice_matches(player_one_id, invite_code)
    values (v_uid, v_code)
    returning id into v_match_id;

    return public.norse_dice_snapshot(v_match_id);
end;
$$;

create or replace function public.norse_dice_join_room(p_code text)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_uid uuid := auth.uid();
    v_match public.norse_dice_matches%rowtype;
begin
    if v_uid is null then raise exception 'Authentication required'; end if;
    if nullif(trim(p_code), '') is null then raise exception 'Enter a room code'; end if;
    perform pg_advisory_xact_lock(91422, 1);

    update public.norse_dice_matches
    set status = 'expired', updated_at = now()
    where status in ('waiting', 'active') and expires_at <= now();

    if exists (
        select 1 from public.norse_dice_matches
        where status = 'active' and (player_one_id = v_uid or player_two_id = v_uid)
    ) then
        raise exception 'Finish your active Norse Dice match before joining another room';
    end if;

    select * into v_match
    from public.norse_dice_matches
    where invite_code = upper(trim(p_code))
      and status = 'waiting'
      and expires_at > now()
      and player_one_id <> v_uid
    for update;

    if not found then
        raise exception 'Room code is invalid, expired, or already full';
    end if;

    if exists (
        select 1 from public.norse_dice_matches
        where status = 'waiting' and player_one_id = v_uid and expires_at > now()
    ) then
        raise exception 'Cancel your own waiting room before joining another room';
    end if;

    update public.norse_dice_matches
    set player_two_id = v_uid,
        status = 'active',
        expires_at = now() + interval '24 hours',
        updated_at = now()
    where id = v_match.id;

    insert into public.norse_dice_round_players(match_id, round_number, player_id, dice)
    values
        (v_match.id, 1, v_match.player_one_id, public.norse_dice_roll_five()),
        (v_match.id, 1, v_uid, public.norse_dice_roll_five());

    return public.norse_dice_snapshot(v_match.id);
end;
$$;

create or replace function public.norse_dice_get_match(p_match_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_uid uuid := auth.uid();
begin
    if v_uid is null then raise exception 'Authentication required'; end if;

    update public.norse_dice_matches
    set status = 'expired', updated_at = now()
    where id = p_match_id
      and status in ('waiting', 'active')
      and expires_at <= now()
      and (player_one_id = v_uid or player_two_id = v_uid);

    return public.norse_dice_snapshot(p_match_id);
end;
$$;

create or replace function public.norse_dice_reroll(
    p_match_id uuid,
    p_lock_indices integer[] default '{}'::integer[]
)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_uid uuid := auth.uid();
    v_match public.norse_dice_matches%rowtype;
    v_round public.norse_dice_round_players%rowtype;
    v_locked integer[];
    v_dice jsonb := '[]'::jsonb;
    v_faces text[] := array['BLADE', 'ARROW', 'GUARD', 'WARD', 'RAIDER', 'RUNE'];
    v_index integer;
    v_face text;
begin
    if v_uid is null then raise exception 'Authentication required'; end if;
    if p_lock_indices is null then p_lock_indices := '{}'::integer[]; end if;
    if exists (
        select 1 from unnest(p_lock_indices) as selected(idx)
        where selected.idx < 0 or selected.idx > 4
    ) then raise exception 'Invalid dice selection'; end if;

    select * into v_match from public.norse_dice_matches
    where id = p_match_id for update;
    if not found or v_match.status <> 'active' then raise exception 'Match is not active'; end if;
    if v_match.player_one_id <> v_uid and v_match.player_two_id <> v_uid then
        raise exception 'You are not a participant in this match';
    end if;
    if v_match.expires_at <= now() then
        update public.norse_dice_matches set status = 'expired', updated_at = now()
        where id = p_match_id;
        return public.norse_dice_snapshot(p_match_id);
    end if;

    select * into v_round
    from public.norse_dice_round_players
    where match_id = p_match_id
      and round_number = v_match.current_round
      and player_id = v_uid
    for update;

    if not found then raise exception 'Your dice are not ready'; end if;
    if v_round.finalized then raise exception 'Your selection is already submitted'; end if;
    if v_round.submission_error is not null then
        raise exception 'Your dice are locked; choose a different God Favor ability';
    end if;
    if v_round.rerolls_used >= 2 then raise exception 'No rerolls remaining'; end if;

    select coalesce(array_agg(distinct item order by item), '{}'::integer[])
    into v_locked
    from unnest(v_round.locked_indices || p_lock_indices) as locked(item);

    if cardinality(v_locked) >= 5 then
        raise exception 'All dice are locked. Submit your final selection instead';
    end if;

    for v_index in 0..4 loop
        if v_index = any(v_locked) then
            v_dice := v_dice || jsonb_build_array(v_round.dice -> v_index);
        else
            v_face := v_faces[1 + floor(random() * array_length(v_faces, 1))::integer];
            v_dice := v_dice || jsonb_build_array(v_face);
        end if;
    end loop;

    update public.norse_dice_round_players
    set dice = v_dice,
        locked_indices = v_locked,
        rerolls_used = rerolls_used + 1
    where match_id = p_match_id
      and round_number = v_match.current_round
      and player_id = v_uid;

    return public.norse_dice_snapshot(p_match_id);
end;
$$;

create or replace function public.norse_dice_submit_selection(
    p_match_id uuid,
    p_ability text default 'NONE'
)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_uid uuid := auth.uid();
    v_match public.norse_dice_matches%rowtype;
    v_round public.norse_dice_round_players%rowtype;
begin
    if v_uid is null then raise exception 'Authentication required'; end if;
    if p_ability is null or p_ability not in ('NONE', 'STONEWALL', 'STORM_VOLLEY', 'RAVENS_BARGAIN', 'HEARTH_RENEWAL') then
        raise exception 'Invalid God Favor ability';
    end if;

    select * into v_match from public.norse_dice_matches
    where id = p_match_id for update;
    if not found or v_match.status <> 'active' then raise exception 'Match is not active'; end if;
    if v_match.player_one_id <> v_uid and v_match.player_two_id <> v_uid then
        raise exception 'You are not a participant in this match';
    end if;
    if v_match.expires_at <= now() then
        update public.norse_dice_matches
        set status = 'expired', updated_at = now()
        where id = p_match_id;
        return public.norse_dice_snapshot(p_match_id);
    end if;

    select * into v_round
    from public.norse_dice_round_players
    where match_id = p_match_id
      and round_number = v_match.current_round
      and player_id = v_uid
    for update;

    if not found then raise exception 'Your dice are not ready'; end if;
    if v_round.finalized then raise exception 'Your selection is already submitted'; end if;

    update public.norse_dice_round_players
    set finalized = true,
        ability = p_ability,
        submission_error = null,
        submitted_at = now()
    where match_id = p_match_id
      and round_number = v_match.current_round
      and player_id = v_uid;

    perform public.norse_dice_resolve_if_ready(p_match_id);

    return public.norse_dice_snapshot(p_match_id);
end;
$$;

create or replace function public.norse_dice_cancel_room(p_match_id uuid)
returns boolean
language plpgsql
security definer
set search_path = public, auth
as $$
declare v_uid uuid := auth.uid();
begin
    if v_uid is null then raise exception 'Authentication required'; end if;

    update public.norse_dice_matches
    set status = 'cancelled', updated_at = now()
    where id = p_match_id
      and player_one_id = v_uid
      and status = 'waiting';

    if not found then
        raise exception 'Waiting room not found or it has already been joined';
    end if;
    return true;
end;
$$;

create or replace function public.norse_dice_forfeit_match(p_match_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_uid uuid := auth.uid();
    v_match public.norse_dice_matches%rowtype;
    v_winner uuid;
begin
    if v_uid is null then raise exception 'Authentication required'; end if;
    select * into v_match from public.norse_dice_matches
    where id = p_match_id for update;

    if not found or v_match.status <> 'active' then raise exception 'Match is not active'; end if;
    if v_match.player_one_id = v_uid then
        v_winner := v_match.player_two_id;
    elsif v_match.player_two_id = v_uid then
        v_winner := v_match.player_one_id;
    else
        raise exception 'You are not a participant in this match';
    end if;

    if v_match.expires_at <= now() then
        update public.norse_dice_matches
        set status = 'expired', updated_at = now()
        where id = p_match_id;
        return public.norse_dice_snapshot(p_match_id);
    end if;

    update public.norse_dice_matches
    set status = 'finished',
        winner_id = v_winner,
        last_resolution = jsonb_build_object(
            'round_number', v_match.current_round,
            'outcome', 'forfeit',
            'forfeited_by', v_uid,
            'winner_id', v_winner
        ),
        updated_at = now()
    where id = p_match_id;

    return public.norse_dice_snapshot(p_match_id);
end;
$$;

-- Internal helpers must not be callable by clients.
revoke all on function public.norse_dice_roll_five() from public, anon, authenticated;
revoke all on function public.norse_dice_count(jsonb, text) from public, anon, authenticated;
revoke all on function public.norse_dice_snapshot(uuid) from public, anon, authenticated;
revoke all on function public.norse_dice_resolve_if_ready(uuid) from public, anon, authenticated;

-- Expose only participant-checked RPC entry points.
revoke all on function public.norse_dice_create_room() from public, anon;
revoke all on function public.norse_dice_join_room(text) from public, anon;
revoke all on function public.norse_dice_get_match(uuid) from public, anon;
revoke all on function public.norse_dice_reroll(uuid, integer[]) from public, anon;
revoke all on function public.norse_dice_submit_selection(uuid, text) from public, anon;
revoke all on function public.norse_dice_cancel_room(uuid) from public, anon;
revoke all on function public.norse_dice_forfeit_match(uuid) from public, anon;

grant execute on function public.norse_dice_create_room() to authenticated;
grant execute on function public.norse_dice_join_room(text) to authenticated;
grant execute on function public.norse_dice_get_match(uuid) to authenticated;
grant execute on function public.norse_dice_reroll(uuid, integer[]) to authenticated;
grant execute on function public.norse_dice_submit_selection(uuid, text) to authenticated;
grant execute on function public.norse_dice_cancel_room(uuid) to authenticated;
grant execute on function public.norse_dice_forfeit_match(uuid) to authenticated;

do $$
begin
    if exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
        begin
            alter publication supabase_realtime add table public.norse_dice_matches;
        exception when duplicate_object then
            null;
        end;
    end if;
end;
$$;

commit;

-- Norse Dice: detailed round result hold + two-player continue gate.
-- The round stays on the resolved round until BOTH participants continue.

ALTER TABLE public.norse_dice_matches
    ADD COLUMN IF NOT EXISTS player_one_continue boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS player_two_continue boolean NOT NULL DEFAULT false;

CREATE OR REPLACE FUNCTION public.norse_dice_resolve_if_ready(p_match_id uuid)
 RETURNS void
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'auth'
AS $function$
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
        player_one_continue = false,
        player_two_continue = false,
        expires_at = case when v_outcome = 'ongoing'
            then now() + interval '24 hours' else expires_at end,
        updated_at = now()
    where id = p_match_id;
end;
$function$;

CREATE OR REPLACE FUNCTION public.norse_dice_snapshot(p_match_id uuid)
 RETURNS jsonb
 LANGUAGE sql
 STABLE SECURITY DEFINER
 SET search_path TO 'public', 'auth'
AS $function$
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
        'my_continue', case when m.player_one_id = auth.uid()
            then coalesce(m.player_one_continue, false)
            else coalesce(m.player_two_continue, false) end,
        'opponent_continue', case when m.player_one_id = auth.uid()
            then coalesce(m.player_two_continue, false)
            else coalesce(m.player_one_continue, false) end,
        'last_resolution', m.last_resolution,
        'created_at', m.created_at,
        'updated_at', m.updated_at
    )
    from public.norse_dice_matches m
    where m.id = p_match_id
      and (m.player_one_id = auth.uid() or m.player_two_id = auth.uid());
$function$;

CREATE OR REPLACE FUNCTION public.norse_dice_continue_round(p_match_id uuid)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'auth'
AS $function$
declare
    v_uid uuid := auth.uid();
    v_match public.norse_dice_matches%rowtype;
begin
    if v_uid is null then
        raise exception 'Authentication required';
    end if;

    select * into v_match
    from public.norse_dice_matches
    where id = p_match_id
    for update;

    if not found then
        raise exception 'Match not found';
    end if;
    if v_match.status <> 'active' then
        raise exception 'This match is no longer active';
    end if;
    if v_match.player_one_id <> v_uid and v_match.player_two_id <> v_uid then
        raise exception 'You are not a participant in this match';
    end if;
    if v_match.expires_at <= now() then
        update public.norse_dice_matches
        set status = 'expired', updated_at = now()
        where id = p_match_id;
        return public.norse_dice_snapshot(p_match_id);
    end if;
    if v_match.last_resolution is null
       or coalesce((v_match.last_resolution ->> 'outcome'), '') <> 'ongoing' then
        raise exception 'There is no completed round waiting for continuation';
    end if;

    -- Make a retried Continue request harmless if the other player already
    -- continued and the next round has already been created.
    if coalesce((v_match.last_resolution ->> 'round_number')::integer, -1) < v_match.current_round then
        return public.norse_dice_snapshot(p_match_id);
    end if;
    if coalesce((v_match.last_resolution ->> 'round_number')::integer, -1) > v_match.current_round then
        raise exception 'Round state is inconsistent; refresh the match';
    end if;

    update public.norse_dice_matches
    set player_one_continue = player_one_continue OR (player_one_id = v_uid),
        player_two_continue = player_two_continue OR (player_two_id = v_uid),
        updated_at = now()
    where id = p_match_id;

    select * into v_match
    from public.norse_dice_matches
    where id = p_match_id;

    if v_match.player_one_continue AND v_match.player_two_continue then
        update public.norse_dice_matches
        set current_round = current_round + 1,
            player_one_continue = false,
            player_two_continue = false,
            expires_at = now() + interval '24 hours',
            updated_at = now()
        where id = p_match_id
        returning * into v_match;

        insert into public.norse_dice_round_players(match_id, round_number, player_id, dice)
        values
            (p_match_id, v_match.current_round, v_match.player_one_id, public.norse_dice_roll_five()),
            (p_match_id, v_match.current_round, v_match.player_two_id, public.norse_dice_roll_five());
    end if;

    return public.norse_dice_snapshot(p_match_id);
end;
$function$;

REVOKE ALL ON FUNCTION public.norse_dice_continue_round(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.norse_dice_continue_round(uuid) TO authenticated, service_role;

NOTIFY pgrst, 'reload schema';

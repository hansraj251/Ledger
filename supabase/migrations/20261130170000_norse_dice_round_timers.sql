BEGIN;

-- Server-authoritative Norse Dice timers.
-- A turn has 60 seconds; the post-round result/continue phase has 45 seconds.
ALTER TABLE public.norse_dice_matches
    ADD COLUMN IF NOT EXISTS round_deadline_at timestamptz,
    ADD COLUMN IF NOT EXISTS continue_deadline_at timestamptz;

-- Set deadlines at the database transition, not from a device clock.
CREATE OR REPLACE FUNCTION public.norse_dice_set_phase_deadlines()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $function$
BEGIN
    IF NEW.status <> 'active' THEN
        NEW.round_deadline_at := NULL;
        NEW.continue_deadline_at := NULL;
    ELSIF OLD.status = 'waiting' AND NEW.status = 'active' THEN
        NEW.round_deadline_at := now() + interval '60 seconds';
        NEW.continue_deadline_at := NULL;
    ELSIF NEW.current_round > OLD.current_round THEN
        NEW.round_deadline_at := now() + interval '60 seconds';
        NEW.continue_deadline_at := NULL;
    ELSIF NEW.last_resolution IS DISTINCT FROM OLD.last_resolution
          AND coalesce(NEW.last_resolution ->> 'outcome', '') = 'ongoing' THEN
        NEW.round_deadline_at := NULL;
        NEW.continue_deadline_at := now() + interval '45 seconds';
    END IF;
    RETURN NEW;
END;
$function$;

DROP TRIGGER IF EXISTS norse_dice_phase_deadlines_trg ON public.norse_dice_matches;
CREATE TRIGGER norse_dice_phase_deadlines_trg
BEFORE UPDATE ON public.norse_dice_matches
FOR EACH ROW EXECUTE FUNCTION public.norse_dice_set_phase_deadlines();

-- Give matches already in progress a deadline when this migration is deployed.
UPDATE public.norse_dice_matches
SET continue_deadline_at = CASE
        WHEN coalesce(last_resolution ->> 'outcome', '') = 'ongoing'
         AND coalesce((last_resolution ->> 'round_number')::integer, -1) = current_round
        THEN now() + interval '45 seconds'
        ELSE NULL
    END,
    round_deadline_at = CASE
        WHEN coalesce(last_resolution ->> 'outcome', '') = 'ongoing'
         AND coalesce((last_resolution ->> 'round_number')::integer, -1) = current_round
        THEN NULL
        ELSE now() + interval '60 seconds'
    END
WHERE status = 'active'
  AND round_deadline_at IS NULL
  AND continue_deadline_at IS NULL;

-- Reject late dice/reroll/submission writes even if a client calls an RPC
-- between timer expiry and the next polling refresh. Timer processing itself
-- is explicitly allowed through a transaction-local flag.
CREATE OR REPLACE FUNCTION public.norse_dice_enforce_round_deadline()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $function$
DECLARE
    v_deadline timestamptz;
BEGIN
    IF current_setting('norse_dice.timer_processing', true) = 'on' THEN
        RETURN NEW;
    END IF;

    SELECT m.round_deadline_at INTO v_deadline
    FROM public.norse_dice_matches m
    WHERE m.id = NEW.match_id
      AND m.status = 'active'
      AND m.current_round = NEW.round_number;

    IF v_deadline IS NOT NULL AND v_deadline <= now()
       AND (NEW.dice IS DISTINCT FROM OLD.dice
         OR NEW.locked_indices IS DISTINCT FROM OLD.locked_indices
         OR NEW.finalized IS DISTINCT FROM OLD.finalized
         OR NEW.ability IS DISTINCT FROM OLD.ability) THEN
        RAISE EXCEPTION 'The 60-second selection timer has expired. Your current dice will be submitted automatically.';
    END IF;
    RETURN NEW;
END;
$function$;

DROP TRIGGER IF EXISTS norse_dice_round_deadline_guard_trg ON public.norse_dice_round_players;
CREATE TRIGGER norse_dice_round_deadline_guard_trg
BEFORE UPDATE ON public.norse_dice_round_players
FOR EACH ROW EXECUTE FUNCTION public.norse_dice_enforce_round_deadline();

-- Called by get_match/continue_round. It advances expired phases even if a
-- player has closed the app; the next participant poll/resume performs it.
CREATE OR REPLACE FUNCTION public.norse_dice_process_timers(p_match_id uuid)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $function$
DECLARE
    v_match public.norse_dice_matches%rowtype;
BEGIN
    SELECT * INTO v_match
    FROM public.norse_dice_matches
    WHERE id = p_match_id
    FOR UPDATE;

    IF NOT FOUND OR v_match.status <> 'active' THEN
        RETURN;
    END IF;

    -- 45-second result phase: automatically mark both players ready.
    IF v_match.continue_deadline_at IS NOT NULL
       AND v_match.continue_deadline_at <= now()
       AND coalesce(v_match.last_resolution ->> 'outcome', '') = 'ongoing' THEN
        UPDATE public.norse_dice_matches
        SET current_round = current_round + 1,
            player_one_continue = false,
            player_two_continue = false,
            updated_at = now()
        WHERE id = p_match_id
        RETURNING * INTO v_match;

        INSERT INTO public.norse_dice_round_players(match_id, round_number, player_id, dice)
        VALUES
            (p_match_id, v_match.current_round, v_match.player_one_id, public.norse_dice_roll_five()),
            (p_match_id, v_match.current_round, v_match.player_two_id, public.norse_dice_roll_five())
        ON CONFLICT DO NOTHING;
        RETURN;
    END IF;

    -- 60-second selection phase: submit current dice for anyone who has not
    -- submitted. Timed-out players use NONE, so incomplete rerolls are valid.
    IF v_match.round_deadline_at IS NOT NULL
       AND v_match.round_deadline_at <= now()
       AND (v_match.continue_deadline_at IS NULL) THEN
        PERFORM set_config('norse_dice.timer_processing', 'on', true);
        UPDATE public.norse_dice_round_players
        SET finalized = true,
            ability = CASE WHEN finalized AND submission_error IS NULL THEN ability ELSE 'NONE' END,
            submission_error = NULL,
            submitted_at = coalesce(submitted_at, now())
        WHERE match_id = p_match_id
          AND round_number = v_match.current_round;

        PERFORM public.norse_dice_resolve_if_ready(p_match_id);

        -- If the resolver rejected an unaffordable ability, time has expired:
        -- replace only that rejected choice with NONE and resolve again.
        UPDATE public.norse_dice_round_players
        SET finalized = true,
            ability = 'NONE',
            submission_error = NULL,
            submitted_at = coalesce(submitted_at, now())
        WHERE match_id = p_match_id
          AND round_number = v_match.current_round
          AND submission_error IS NOT NULL;

        PERFORM public.norse_dice_resolve_if_ready(p_match_id);
        PERFORM set_config('norse_dice.timer_processing', 'off', true);
    END IF;
END;
$function$;

-- Snapshot carries absolute server deadlines for synchronized client countdowns.
CREATE OR REPLACE FUNCTION public.norse_dice_snapshot(p_match_id uuid)
RETURNS jsonb
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $function$
    SELECT jsonb_build_object(
        'id', m.id,
        'invite_code', m.invite_code,
        'match_type', m.match_type,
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
        'round_deadline_at', m.round_deadline_at,
        'continue_deadline_at', m.continue_deadline_at,
        'my_dice', (
            SELECT rp.dice FROM public.norse_dice_round_players rp
            WHERE rp.match_id = m.id AND rp.round_number = m.current_round AND rp.player_id = auth.uid()
        ),
        'my_locked_indices', coalesce((
            SELECT to_jsonb(rp.locked_indices) FROM public.norse_dice_round_players rp
            WHERE rp.match_id = m.id AND rp.round_number = m.current_round AND rp.player_id = auth.uid()
        ), '[]'::jsonb),
        'my_rerolls_used', coalesce((
            SELECT rp.rerolls_used FROM public.norse_dice_round_players rp
            WHERE rp.match_id = m.id AND rp.round_number = m.current_round AND rp.player_id = auth.uid()
        ), 0),
        'my_finalized', coalesce((
            SELECT rp.finalized FROM public.norse_dice_round_players rp
            WHERE rp.match_id = m.id AND rp.round_number = m.current_round AND rp.player_id = auth.uid()
        ), false),
        'my_submission_error', (
            SELECT rp.submission_error FROM public.norse_dice_round_players rp
            WHERE rp.match_id = m.id AND rp.round_number = m.current_round AND rp.player_id = auth.uid()
        ),
        'opponent_finalized', coalesce((
            SELECT rp.finalized FROM public.norse_dice_round_players rp
            WHERE rp.match_id = m.id AND rp.round_number = m.current_round AND rp.player_id <> auth.uid()
        ), false),
        'opponent_dice', CASE
            WHEN coalesce((SELECT rp.finalized FROM public.norse_dice_round_players rp
                WHERE rp.match_id = m.id AND rp.round_number = m.current_round AND rp.player_id = auth.uid()), false)
             AND coalesce((SELECT rp.finalized FROM public.norse_dice_round_players rp
                WHERE rp.match_id = m.id AND rp.round_number = m.current_round AND rp.player_id <> auth.uid()), false)
            THEN (SELECT rp.dice FROM public.norse_dice_round_players rp
                WHERE rp.match_id = m.id AND rp.round_number = m.current_round AND rp.player_id <> auth.uid())
            ELSE NULL END,
        'my_ability', (SELECT rp.ability FROM public.norse_dice_round_players rp
            WHERE rp.match_id = m.id AND rp.round_number = m.current_round AND rp.player_id = auth.uid()),
        'opponent_ability', CASE
            WHEN coalesce((SELECT rp.finalized FROM public.norse_dice_round_players rp
                WHERE rp.match_id = m.id AND rp.round_number = m.current_round AND rp.player_id = auth.uid()), false)
             AND coalesce((SELECT rp.finalized FROM public.norse_dice_round_players rp
                WHERE rp.match_id = m.id AND rp.round_number = m.current_round AND rp.player_id <> auth.uid()), false)
            THEN (SELECT rp.ability FROM public.norse_dice_round_players rp
                WHERE rp.match_id = m.id AND rp.round_number = m.current_round AND rp.player_id <> auth.uid())
            ELSE NULL END,
        'my_continue', CASE WHEN m.player_one_id = auth.uid()
            THEN coalesce(m.player_one_continue, false) ELSE coalesce(m.player_two_continue, false) END,
        'opponent_continue', CASE WHEN m.player_one_id = auth.uid()
            THEN coalesce(m.player_two_continue, false) ELSE coalesce(m.player_one_continue, false) END,
        'last_resolution', m.last_resolution,
        'created_at', m.created_at,
        'updated_at', m.updated_at
    )
    FROM public.norse_dice_matches m
    WHERE m.id = p_match_id
      AND (m.player_one_id = auth.uid() OR m.player_two_id = auth.uid());
$function$;

CREATE OR REPLACE FUNCTION public.norse_dice_get_match(p_match_id uuid)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $function$
DECLARE
    v_uid uuid := auth.uid();
BEGIN
    IF v_uid IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;
    IF NOT EXISTS (SELECT 1 FROM public.norse_dice_matches
        WHERE id = p_match_id AND (player_one_id = v_uid OR player_two_id = v_uid)) THEN
        RAISE EXCEPTION 'Match not found or you are not a participant';
    END IF;

    PERFORM public.norse_dice_process_timers(p_match_id);

    UPDATE public.norse_dice_matches
    SET status = 'expired', updated_at = now()
    WHERE id = p_match_id AND status = 'active' AND expires_at <= now();

    RETURN public.norse_dice_snapshot(p_match_id);
END;
$function$;

CREATE OR REPLACE FUNCTION public.norse_dice_continue_round(p_match_id uuid)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $function$
DECLARE
    v_uid uuid := auth.uid();
    v_match public.norse_dice_matches%rowtype;
BEGIN
    IF v_uid IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;

    PERFORM public.norse_dice_process_timers(p_match_id);

    SELECT * INTO v_match FROM public.norse_dice_matches
    WHERE id = p_match_id FOR UPDATE;

    IF NOT FOUND THEN RAISE EXCEPTION 'Match not found'; END IF;
    IF v_match.status <> 'active' THEN RAISE EXCEPTION 'This match is no longer active'; END IF;
    IF v_match.player_one_id <> v_uid AND v_match.player_two_id <> v_uid THEN
        RAISE EXCEPTION 'You are not a participant in this match';
    END IF;
    IF v_match.expires_at <= now() THEN
        UPDATE public.norse_dice_matches SET status = 'expired', updated_at = now() WHERE id = p_match_id;
        RETURN public.norse_dice_snapshot(p_match_id);
    END IF;
    IF v_match.last_resolution IS NULL
       OR coalesce(v_match.last_resolution ->> 'outcome', '') <> 'ongoing' THEN
        RAISE EXCEPTION 'There is no completed round waiting for continuation';
    END IF;
    IF coalesce((v_match.last_resolution ->> 'round_number')::integer, -1) < v_match.current_round THEN
        RETURN public.norse_dice_snapshot(p_match_id);
    END IF;
    IF coalesce((v_match.last_resolution ->> 'round_number')::integer, -1) > v_match.current_round THEN
        RAISE EXCEPTION 'Round state is inconsistent; refresh the match';
    END IF;

    UPDATE public.norse_dice_matches
    SET player_one_continue = player_one_continue OR (player_one_id = v_uid),
        player_two_continue = player_two_continue OR (player_two_id = v_uid),
        updated_at = now()
    WHERE id = p_match_id;

    SELECT * INTO v_match FROM public.norse_dice_matches WHERE id = p_match_id;
    IF v_match.player_one_continue AND v_match.player_two_continue THEN
        UPDATE public.norse_dice_matches
        SET current_round = current_round + 1,
            player_one_continue = false,
            player_two_continue = false,
            updated_at = now()
        WHERE id = p_match_id
        RETURNING * INTO v_match;

        INSERT INTO public.norse_dice_round_players(match_id, round_number, player_id, dice)
        VALUES
            (p_match_id, v_match.current_round, v_match.player_one_id, public.norse_dice_roll_five()),
            (p_match_id, v_match.current_round, v_match.player_two_id, public.norse_dice_roll_five())
        ON CONFLICT DO NOTHING;
    END IF;

    RETURN public.norse_dice_snapshot(p_match_id);
END;
$function$;

REVOKE ALL ON FUNCTION public.norse_dice_process_timers(uuid) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.norse_dice_set_phase_deadlines() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.norse_dice_enforce_round_deadline() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.norse_dice_snapshot(uuid) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.norse_dice_get_match(uuid) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.norse_dice_continue_round(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.norse_dice_get_match(uuid) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.norse_dice_continue_round(uuid) TO authenticated, service_role;

NOTIFY pgrst, 'reload schema';
COMMIT;

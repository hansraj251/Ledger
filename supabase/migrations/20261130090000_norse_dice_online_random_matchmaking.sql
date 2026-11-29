BEGIN;

-- Norse Dice: online-only random matchmaking.
-- Existing matches default to private, preserving current private-room behavior.

ALTER TABLE public.norse_dice_matches
    ADD COLUMN IF NOT EXISTS match_type text NOT NULL DEFAULT 'private';

DO $migration$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'norse_dice_matches_match_type_check'
          AND conrelid = 'public.norse_dice_matches'::regclass
    ) THEN
        ALTER TABLE public.norse_dice_matches
            ADD CONSTRAINT norse_dice_matches_match_type_check
            CHECK (match_type IN ('private', 'random'));
    END IF;
END;
$migration$;

CREATE INDEX IF NOT EXISTS norse_dice_matches_random_waiting_idx
    ON public.norse_dice_matches (updated_at, created_at)
    WHERE status = 'waiting' AND match_type = 'random';

-- Random matchmaking: pair with the oldest waiting random queue entry,
-- or create a waiting queue entry. The same advisory lock used by private
-- create/join prevents two callers from claiming the same waiting match.
CREATE OR REPLACE FUNCTION public.norse_dice_random_match()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
    v_uid uuid := auth.uid();
    v_match public.norse_dice_matches%rowtype;
    v_match_id uuid;
    v_code text;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    PERFORM pg_advisory_xact_lock(91422, 1);

    UPDATE public.norse_dice_matches
    SET status = 'expired', updated_at = now()
    WHERE status IN ('waiting', 'active')
      AND expires_at <= now();

    IF EXISTS (
        SELECT 1
        FROM public.norse_dice_matches
        WHERE status IN ('waiting', 'active')
          AND (player_one_id = v_uid OR player_two_id = v_uid)
    ) THEN
        RAISE EXCEPTION 'You already have an open or active Norse Dice match';
    END IF;

    SELECT * INTO v_match
    FROM public.norse_dice_matches
    WHERE match_type = 'random'
      AND status = 'waiting'
      AND expires_at > now()
      AND player_one_id <> v_uid
      AND player_two_id IS NULL
    ORDER BY created_at ASC
    LIMIT 1
    FOR UPDATE;

    IF FOUND THEN
        UPDATE public.norse_dice_matches
        SET player_two_id = v_uid,
            status = 'active',
            expires_at = now() + interval '24 hours',
            updated_at = now()
        WHERE id = v_match.id;

        INSERT INTO public.norse_dice_round_players(match_id, round_number, player_id, dice)
        VALUES
            (v_match.id, 1, v_match.player_one_id, public.norse_dice_roll_five()),
            (v_match.id, 1, v_uid, public.norse_dice_roll_five());

        RETURN public.norse_dice_snapshot(v_match.id);
    END IF;

    LOOP
        v_code := upper(substr(replace(gen_random_uuid()::text, '-', ''), 1, 6));
        EXIT WHEN NOT EXISTS (
            SELECT 1 FROM public.norse_dice_matches WHERE invite_code = v_code
        );
    END LOOP;

    INSERT INTO public.norse_dice_matches(player_one_id, invite_code, match_type)
    VALUES (v_uid, v_code, 'random')
    RETURNING id INTO v_match_id;

    RETURN public.norse_dice_snapshot(v_match_id);
END;
$function$;

REVOKE ALL ON FUNCTION public.norse_dice_random_match() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.norse_dice_random_match() TO authenticated, service_role;

-- Ensure private invite codes can never be used to enter a random queue match.
CREATE OR REPLACE FUNCTION public.norse_dice_join_room(p_code text)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'auth'
AS $function$
DECLARE
    v_uid uuid := auth.uid();
    v_match public.norse_dice_matches%rowtype;
BEGIN
    IF v_uid IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;
    IF nullif(trim(p_code), '') IS NULL THEN RAISE EXCEPTION 'Enter a room code'; END IF;
    PERFORM pg_advisory_xact_lock(91422, 1);

    UPDATE public.norse_dice_matches
    SET status = 'expired', updated_at = now()
    WHERE status IN ('waiting', 'active') AND expires_at <= now();

    IF EXISTS (
        SELECT 1 FROM public.norse_dice_matches
        WHERE status = 'active' AND (player_one_id = v_uid OR player_two_id = v_uid)
    ) THEN
        RAISE EXCEPTION 'Finish your active Norse Dice match before joining another room';
    END IF;

    SELECT * INTO v_match
    FROM public.norse_dice_matches
    WHERE invite_code = upper(trim(p_code))
      AND match_type = 'private'
      AND status = 'waiting'
      AND expires_at > now()
      AND player_one_id <> v_uid
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Room code is invalid, expired, or already full';
    END IF;

    IF EXISTS (
        SELECT 1 FROM public.norse_dice_matches
        WHERE status = 'waiting' AND player_one_id = v_uid AND expires_at > now()
    ) THEN
        RAISE EXCEPTION 'Cancel your own waiting room before joining another room';
    END IF;

    UPDATE public.norse_dice_matches
    SET player_two_id = v_uid,
        status = 'active',
        expires_at = now() + interval '24 hours',
        updated_at = now()
    WHERE id = v_match.id;

    INSERT INTO public.norse_dice_round_players(match_id, round_number, player_id, dice)
    VALUES
        (v_match.id, 1, v_match.player_one_id, public.norse_dice_roll_five()),
        (v_match.id, 1, v_uid, public.norse_dice_roll_five());

    RETURN public.norse_dice_snapshot(v_match.id);
END;
$function$;

-- Include match_type in the participant-only snapshot consumed by the app.
CREATE OR REPLACE FUNCTION public.norse_dice_snapshot(p_match_id uuid)
RETURNS jsonb
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path TO 'public', 'auth'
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
        'my_dice', (
            SELECT rp.dice FROM public.norse_dice_round_players rp
            WHERE rp.match_id = m.id AND rp.round_number = m.current_round
              AND rp.player_id = auth.uid()
        ),
        'my_locked_indices', coalesce((
            SELECT to_jsonb(rp.locked_indices) FROM public.norse_dice_round_players rp
            WHERE rp.match_id = m.id AND rp.round_number = m.current_round
              AND rp.player_id = auth.uid()
        ), '[]'::jsonb),
        'my_rerolls_used', coalesce((
            SELECT rp.rerolls_used FROM public.norse_dice_round_players rp
            WHERE rp.match_id = m.id AND rp.round_number = m.current_round
              AND rp.player_id = auth.uid()
        ), 0),
        'my_finalized', coalesce((
            SELECT rp.finalized FROM public.norse_dice_round_players rp
            WHERE rp.match_id = m.id AND rp.round_number = m.current_round
              AND rp.player_id = auth.uid()
        ), false),
        'my_submission_error', (
            SELECT rp.submission_error FROM public.norse_dice_round_players rp
            WHERE rp.match_id = m.id AND rp.round_number = m.current_round
              AND rp.player_id = auth.uid()
        ),
        'opponent_finalized', coalesce((
            SELECT rp.finalized FROM public.norse_dice_round_players rp
            WHERE rp.match_id = m.id AND rp.round_number = m.current_round
              AND rp.player_id <> auth.uid()
        ), false),
        'opponent_dice', CASE
            WHEN coalesce((
                SELECT rp.finalized FROM public.norse_dice_round_players rp
                WHERE rp.match_id = m.id AND rp.round_number = m.current_round
                  AND rp.player_id = auth.uid()
            ), false)
            AND coalesce((
                SELECT rp.finalized FROM public.norse_dice_round_players rp
                WHERE rp.match_id = m.id AND rp.round_number = m.current_round
                  AND rp.player_id <> auth.uid()
            ), false)
            THEN (
                SELECT rp.dice FROM public.norse_dice_round_players rp
                WHERE rp.match_id = m.id AND rp.round_number = m.current_round
                  AND rp.player_id <> auth.uid()
            )
            ELSE NULL
        END,
        'my_ability', (
            SELECT rp.ability FROM public.norse_dice_round_players rp
            WHERE rp.match_id = m.id AND rp.round_number = m.current_round
              AND rp.player_id = auth.uid()
        ),
        'opponent_ability', CASE
            WHEN coalesce((
                SELECT rp.finalized FROM public.norse_dice_round_players rp
                WHERE rp.match_id = m.id AND rp.round_number = m.current_round
                  AND rp.player_id = auth.uid()
            ), false)
            AND coalesce((
                SELECT rp.finalized FROM public.norse_dice_round_players rp
                WHERE rp.match_id = m.id AND rp.round_number = m.current_round
                  AND rp.player_id <> auth.uid()
            ), false)
            THEN (
                SELECT rp.ability FROM public.norse_dice_round_players rp
                WHERE rp.match_id = m.id AND rp.round_number = m.current_round
                  AND rp.player_id <> auth.uid()
            )
            ELSE NULL
        END,
        'last_resolution', m.last_resolution,
        'created_at', m.created_at,
        'updated_at', m.updated_at
    )
    FROM public.norse_dice_matches m
    WHERE m.id = p_match_id
      AND (m.player_one_id = auth.uid() OR m.player_two_id = auth.uid());
$function$;

REVOKE ALL ON FUNCTION public.norse_dice_snapshot(uuid) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.norse_dice_snapshot(uuid) TO postgres, service_role;

COMMIT;

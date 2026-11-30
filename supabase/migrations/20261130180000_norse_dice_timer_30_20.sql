BEGIN;

-- Norse Dice timer adjustment: 30 seconds for selection/submission,
-- followed by 20 seconds for the result/continue phase.

DO $migration$
DECLARE
    v_definition text;
BEGIN
    SELECT pg_get_functiondef(
        'public.norse_dice_set_phase_deadlines()'::regprocedure
    ) INTO v_definition;

    IF position('interval ''60 seconds''' in v_definition) = 0 THEN
        RAISE EXCEPTION 'Expected 60-second deadline logic was not found; migration stopped.';
    END IF;
    IF position('interval ''45 seconds''' in v_definition) = 0 THEN
        RAISE EXCEPTION 'Expected 45-second deadline logic was not found; migration stopped.';
    END IF;

    v_definition := replace(v_definition, 'interval ''60 seconds''', 'interval ''30 seconds''');
    v_definition := replace(v_definition, 'interval ''45 seconds''', 'interval ''20 seconds''');
    EXECUTE v_definition;
END;
$migration$;

-- Rebase any currently active phase to the new duration.
UPDATE public.norse_dice_matches
SET round_deadline_at = CASE
        WHEN round_deadline_at IS NOT NULL THEN now() + interval '30 seconds'
        ELSE NULL
    END,
    continue_deadline_at = CASE
        WHEN continue_deadline_at IS NOT NULL THEN now() + interval '20 seconds'
        ELSE NULL
    END
WHERE status = 'active'
  AND (round_deadline_at IS NOT NULL OR continue_deadline_at IS NOT NULL);

DO $migration$
DECLARE
    v_definition text;
BEGIN
    SELECT pg_get_functiondef(
        'public.norse_dice_enforce_round_deadline()'::regprocedure
    ) INTO v_definition;

    v_definition := replace(
        v_definition,
        'The 60-second selection timer has expired.',
        'The 30-second selection timer has expired.'
    );
    EXECUTE v_definition;
END;
$migration$;

NOTIFY pgrst, 'reload schema';
COMMIT;

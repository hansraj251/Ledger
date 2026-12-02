-- Fix Online Party delete request validation.
-- Delete requests intentionally carry an empty proposed_data object. The
-- settlement validation branch previously treated every non-add request as
-- an edit, which rejected transaction_delete, interest_delete and
-- settlement_delete before they could be queued for approval.

BEGIN;

DO $migration$
DECLARE
    v_function_definition text;
    v_updated_definition text;
BEGIN
    SELECT pg_get_functiondef(
        'public.submit_online_party_request(uuid,text,uuid,jsonb,text)'::regprocedure
    )
    INTO v_function_definition;

    IF v_function_definition IS NULL THEN
        RAISE EXCEPTION 'submit_online_party_request function was not found';
    END IF;

    v_updated_definition := regexp_replace(
        v_function_definition,
        $pattern$IF p_request_type <> 'settlement_add'[[:space:]]+AND p_proposed_data = '\{\}'::jsonb THEN$pattern$,
        $replacement$IF p_request_type NOT IN ('settlement_add', 'transaction_delete', 'interest_delete', 'settlement_delete')
           AND p_proposed_data = '{}'::jsonb THEN$replacement$,
        'g'
    );

    IF v_updated_definition = v_function_definition THEN
        RAISE EXCEPTION 'Expected settlement empty-payload validation was not found; migration stopped without changing the function';
    END IF;

    EXECUTE v_updated_definition;
END;
$migration$;

COMMIT;

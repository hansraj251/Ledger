-- Restore Online Party delete request routing and empty-payload validation
-- after the Auto Approval notification migration redefined the function.
-- Preserve all other existing validation and Auto Approval logic.

BEGIN;

DO $migration$
DECLARE
    v_function_definition text;
    v_updated_definition text;
    v_previous_definition text;
BEGIN
    SELECT pg_get_functiondef(
        'public.submit_online_party_request(uuid,text,uuid,jsonb,text)'::regprocedure
    )
    INTO v_function_definition;

    IF v_function_definition IS NULL THEN
        RAISE EXCEPTION 'submit_online_party_request function was not found';
    END IF;

    v_updated_definition := v_function_definition;

    -- 1. Route transaction_delete through transaction validation.
    v_previous_definition := v_updated_definition;

    v_updated_definition := replace(
        v_updated_definition,
        'IF p_request_type IN (''transaction_add'', ''transaction_edit'') THEN',
        'IF p_request_type IN (''transaction_add'', ''transaction_edit'', ''transaction_delete'') THEN'
    );

    IF v_updated_definition = v_previous_definition THEN
        RAISE EXCEPTION 'Could not patch transaction request branch';
    END IF;

    -- 2. Route interest_delete through interest validation.
    v_previous_definition := v_updated_definition;

    v_updated_definition := replace(
        v_updated_definition,
        'ELSIF p_request_type IN (''interest_add'', ''interest_edit'') THEN',
        'ELSIF p_request_type IN (''interest_add'', ''interest_edit'', ''interest_delete'') THEN'
    );

    IF v_updated_definition = v_previous_definition THEN
        RAISE EXCEPTION 'Could not patch interest request branch';
    END IF;

    -- 3. Empty payload is invalid only for transaction_edit.
    v_previous_definition := v_updated_definition;

    v_updated_definition := regexp_replace(
        v_updated_definition,
        $pattern$IF p_request_type <> 'transaction_add'[[:space:]]+AND p_proposed_data = '\{\}'::jsonb THEN$pattern$,
        $replacement$IF p_request_type = 'transaction_edit' AND p_proposed_data = '{}'::jsonb THEN$replacement$,
        'g'
    );

    IF v_updated_definition = v_previous_definition THEN
        RAISE EXCEPTION 'Could not patch transaction empty-payload validation';
    END IF;

    -- 4. Empty payload is invalid only for interest_edit.
    v_previous_definition := v_updated_definition;

    v_updated_definition := regexp_replace(
        v_updated_definition,
        $pattern$IF p_request_type <> 'interest_add'[[:space:]]+AND p_proposed_data = '\{\}'::jsonb THEN$pattern$,
        $replacement$IF p_request_type = 'interest_edit' AND p_proposed_data = '{}'::jsonb THEN$replacement$,
        'g'
    );

    IF v_updated_definition = v_previous_definition THEN
        RAISE EXCEPTION 'Could not patch interest empty-payload validation';
    END IF;

    -- 5. Empty payload is invalid only for settlement_edit.
    v_previous_definition := v_updated_definition;

    v_updated_definition := regexp_replace(
        v_updated_definition,
        $pattern$IF p_request_type <> 'settlement_add'[[:space:]]+AND p_proposed_data = '\{\}'::jsonb THEN$pattern$,
        $replacement$IF p_request_type = 'settlement_edit' AND p_proposed_data = '{}'::jsonb THEN$replacement$,
        'g'
    );

    IF v_updated_definition = v_previous_definition THEN
        RAISE EXCEPTION 'Could not patch settlement empty-payload validation';
    END IF;

    -- Ensure all three delete types remain in the final function.
    IF position('transaction_delete' IN v_updated_definition) = 0
       OR position('interest_delete' IN v_updated_definition) = 0
       OR position('settlement_delete' IN v_updated_definition) = 0 THEN
        RAISE EXCEPTION 'Delete request types missing from patched function';
    END IF;

    EXECUTE v_updated_definition;

    RAISE NOTICE 'Online Party delete validation and routing fixed successfully.';
END;
$migration$;

COMMIT;

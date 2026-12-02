-- Correct Online Party delete request branch routing.
-- Preserve the existing approval workflow and its settlement protection.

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

    v_updated_definition := regexp_replace(
        v_updated_definition,
        $pattern$IF p_request_type IN \('transaction_add', 'transaction_edit'\) THEN$pattern$,
        $replacement$IF p_request_type IN ('transaction_add', 'transaction_edit', 'transaction_delete') THEN$replacement$,
        'g'
    );

    IF v_updated_definition = v_previous_definition THEN
        RAISE EXCEPTION 'Could not patch transaction request branch';
    END IF;

    -- 2. Route interest_delete through interest validation.
    v_previous_definition := v_updated_definition;

    v_updated_definition := regexp_replace(
        v_updated_definition,
        $pattern$ELSIF p_request_type IN \('interest_add', 'interest_edit'\) THEN$pattern$,
        $replacement$ELSIF p_request_type IN ('interest_add', 'interest_edit', 'interest_delete') THEN$replacement$,
        'g'
    );

    IF v_updated_definition = v_previous_definition THEN
        RAISE EXCEPTION 'Could not patch interest request branch';
    END IF;

    -- 3. Empty payload is valid for transaction_delete, not transaction_edit.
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

    -- 4. Empty payload is valid for interest_delete, not interest_edit.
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

    -- 5. Empty payload is valid for settlement_delete, not settlement_edit.
    v_previous_definition := v_updated_definition;

    v_updated_definition := regexp_replace(
        v_updated_definition,
        $pattern$IF p_request_type NOT IN \('settlement_add', 'transaction_delete', 'interest_delete', 'settlement_delete'\)[[:space:]]+AND p_proposed_data = '\{\}'::jsonb THEN$pattern$,
        $replacement$IF p_request_type = 'settlement_edit' AND p_proposed_data = '{}'::jsonb THEN$replacement$,
        'g'
    );

    IF v_updated_definition = v_previous_definition THEN
        RAISE EXCEPTION 'Could not patch settlement empty-payload validation';
    END IF;

    -- 6. Reject transaction deletion at request time if active settlements exist.
    -- The approval function's existing protection remains in place as well.
    v_previous_definition := v_updated_definition;

    v_updated_definition := regexp_replace(
        v_updated_definition,
        $pattern$RAISE EXCEPTION 'Active transaction not found in this connection'[[:space:]]+USING ERRCODE = 'P0002';[[:space:]]+END IF;$pattern$,
        $replacement$RAISE EXCEPTION 'Active transaction not found in this connection'
                    USING ERRCODE = 'P0002';
            END IF;

            IF p_request_type = 'transaction_delete' AND EXISTS (
                SELECT 1
                  FROM public.online_party_settlements AS s
                 WHERE s.transaction_id = p_target_record_id
                   AND s.connection_id = p_connection_id
                   AND s.record_status = 'active'
            ) THEN
                RAISE EXCEPTION 'Delete active settlements before deleting this transaction'
                    USING ERRCODE = '23514';
            END IF;$replacement$,
        ''
    );

    IF v_updated_definition = v_previous_definition THEN
        RAISE EXCEPTION 'Could not add active settlement protection to transaction delete request';
    END IF;

    EXECUTE v_updated_definition;

    RAISE NOTICE 'Online Party delete request validation patched successfully.';
END;
$migration$;

COMMIT;

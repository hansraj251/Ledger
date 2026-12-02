-- Online Party Phase 2B corrective patch
-- Fixes interest aggregation to keep receivable and payable separate.
-- Apply this patch before testing get_online_party_interest_position().
-- No table data is changed.

CREATE OR REPLACE FUNCTION public.get_online_party_interest_position(
    p_connection_id uuid,
    p_as_of_ms bigint DEFAULT ((extract(epoch FROM now()) * 1000)::bigint)
)
RETURNS TABLE (
    accrued_receivable numeric,
    accrued_payable numeric,
    interest_you_got numeric,
    interest_you_gave numeric,
    remaining_receivable numeric,
    remaining_payable numeric
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
    v_actor uuid := auth.uid();
    v_connection public.online_party_connections%ROWTYPE;
    v_as_of_day date;
    v_start_day date;
    v_segment_day date;
    v_settlement_day date;
    v_principal numeric;
    v_interest numeric;
    v_accrued_receivable numeric := 0;
    v_accrued_payable numeric := 0;
    v_interest_got numeric := 0;
    v_interest_gave numeric := 0;
    v_days integer;
    v_viewer_type text;
    v_tx public.online_party_transactions%ROWTYPE;
    v_settlement record;
    v_entry public.online_party_interest_entries%ROWTYPE;
BEGIN
    IF v_actor IS NULL THEN
        RAISE EXCEPTION 'Authentication required' USING ERRCODE = '28000';
    END IF;

    IF p_connection_id IS NULL OR p_as_of_ms IS NULL
       OR p_as_of_ms <= 0 OR p_as_of_ms > 253402300799999 THEN
        RAISE EXCEPTION 'Connection and valid as-of timestamp are required'
            USING ERRCODE = '22023';
    END IF;

    SELECT c.*
      INTO v_connection
      FROM public.online_party_connections AS c
     WHERE c.id = p_connection_id
       AND c.status = 'accepted'
       AND v_actor IN (c.inviter_user_id, c.invitee_user_id);

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Accepted Online Party connection not found'
            USING ERRCODE = '42501';
    END IF;

    v_as_of_day := (
        to_timestamp((p_as_of_ms::numeric / 1000)::double precision)
        AT TIME ZONE 'Asia/Kolkata'
    )::date;

    FOR v_tx IN
        SELECT t.*
          FROM public.online_party_transactions AS t
         WHERE t.connection_id = p_connection_id
           AND t.record_status = 'active'
    LOOP
        IF v_tx.annual_interest_rate <= 0 OR v_tx.amount <= 0 THEN
            CONTINUE;
        END IF;

        v_start_day := (
            to_timestamp((
                CASE
                    WHEN v_tx.transaction_date_ms > 0
                        THEN v_tx.transaction_date_ms::numeric
                    ELSE extract(epoch FROM v_tx.created_at) * 1000
                END / 1000
            )::double precision) AT TIME ZONE 'Asia/Kolkata'
        )::date;

        v_segment_day := v_start_day;
        v_principal := v_tx.amount;
        v_interest := 0;

        FOR v_settlement IN
            SELECT s.id, s.amount,
                   (
                       to_timestamp((s.settlement_date_ms::numeric / 1000)::double precision)
                       AT TIME ZONE 'Asia/Kolkata'
                   )::date AS settlement_day
              FROM public.online_party_settlements AS s
             WHERE s.transaction_id = v_tx.id
               AND s.connection_id = p_connection_id
               AND s.record_status = 'active'
               AND (
                   to_timestamp((s.settlement_date_ms::numeric / 1000)::double precision)
                   AT TIME ZONE 'Asia/Kolkata'
               )::date >= v_start_day
               AND (
                   to_timestamp((s.settlement_date_ms::numeric / 1000)::double precision)
                   AT TIME ZONE 'Asia/Kolkata'
               )::date < v_as_of_day
             ORDER BY settlement_day, s.id
        LOOP
            v_settlement_day := v_settlement.settlement_day;
            v_days := greatest(0, v_settlement_day - v_segment_day);

            v_interest := v_interest
                + (v_principal * v_tx.annual_interest_rate * v_days)
                  / (365 * 100);

            v_principal := greatest(0, v_principal - v_settlement.amount);
            v_segment_day := v_settlement_day;

            EXIT WHEN v_principal <= 0;
        END LOOP;

        IF v_principal > 0 AND v_segment_day < v_as_of_day THEN
            v_days := greatest(0, v_as_of_day - v_segment_day);
            v_interest := v_interest
                + (v_principal * v_tx.annual_interest_rate * v_days)
                  / (365 * 100);
        END IF;

        v_viewer_type := CASE
            WHEN v_tx.created_by = v_actor THEN v_tx.type_from_creator
            WHEN v_tx.type_from_creator = 'GAVE' THEN 'GOT'
            ELSE 'GAVE'
        END;

        -- Keep receivable and payable separate, matching Offline Party's
        -- CREDIT/DEBIT interest-position calculation; do not net them.
        IF v_viewer_type = 'GAVE' THEN
            v_accrued_receivable := v_accrued_receivable + v_interest;
        ELSE
            v_accrued_payable := v_accrued_payable + v_interest;
        END IF;
    END LOOP;

    FOR v_entry IN
        SELECT i.*
          FROM public.online_party_interest_entries AS i
         WHERE i.connection_id = p_connection_id
           AND i.record_status = 'active'
    LOOP
        v_viewer_type := CASE
            WHEN v_entry.created_by = v_actor THEN v_entry.type_from_creator
            WHEN v_entry.type_from_creator = 'GAVE' THEN 'GOT'
            ELSE 'GAVE'
        END;

        IF v_viewer_type = 'GOT' THEN
            v_interest_got := v_interest_got + v_entry.amount;
        ELSE
            v_interest_gave := v_interest_gave + v_entry.amount;
        END IF;
    END LOOP;

    accrued_receivable := v_accrued_receivable;
    accrued_payable := v_accrued_payable;
    interest_you_got := v_interest_got;
    interest_you_gave := v_interest_gave;
    remaining_receivable := greatest(accrued_receivable - interest_you_got, 0);
    remaining_payable := greatest(accrued_payable - interest_you_gave, 0);

    RETURN NEXT;
END;
$function$;

REVOKE ALL ON FUNCTION public.get_online_party_interest_position(uuid, bigint)
    FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.get_online_party_interest_position(uuid, bigint)
    TO authenticated;

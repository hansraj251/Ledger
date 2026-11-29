-- Settlement receiver permission with self-access exception.
-- A member whose setting is OFF may still be the receiver when that
-- member is the authenticated user creating the settlement.
-- Other members cannot select that member as receiver while it is OFF.

-- 1. Update direct settlement transaction INSERT policy.
DROP POLICY IF EXISTS settlement_transactions_insert_member
ON public.cloud_group_settlement_transactions;

CREATE POLICY settlement_transactions_insert_member
ON public.cloud_group_settlement_transactions
FOR INSERT
TO authenticated
WITH CHECK (
    is_cloud_group_member(group_id)
    AND created_by = auth.uid()
    AND EXISTS (
        SELECT 1
        FROM public.cloud_group_members m
        WHERE m.id = cloud_group_settlement_transactions.from_member_id
          AND m.group_id = cloud_group_settlement_transactions.group_id
          AND m.status = 'joined'
    )
    AND EXISTS (
        SELECT 1
        FROM public.cloud_group_members m
        WHERE m.id = cloud_group_settlement_transactions.to_member_id
          AND m.group_id = cloud_group_settlement_transactions.group_id
          AND m.status = 'joined'
          AND (
              m.user_id = auth.uid()
              OR m.allow_settlement_by_others = TRUE
          )
    )
);

-- 2. Update deferred expense/split validation function.
CREATE OR REPLACE FUNCTION public.enforce_settlement_receiver_permission()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_expense_id uuid;
BEGIN
    IF TG_TABLE_NAME = 'cloud_group_expenses' THEN
        IF TG_OP = 'DELETE' THEN
            v_expense_id := OLD.id;
        ELSE
            v_expense_id := NEW.id;
        END IF;
    ELSE
        IF TG_OP = 'DELETE' THEN
            v_expense_id := OLD.expense_id;
        ELSE
            v_expense_id := NEW.expense_id;
        END IF;
    END IF;

    -- Validate only settlement expenses.
    IF NOT EXISTS (
        SELECT 1
        FROM public.cloud_group_expenses e
        WHERE e.id = v_expense_id
          AND lower(btrim(e.title)) = 'settled'
    ) THEN
        RETURN NULL;
    END IF;

    -- An OFF receiver is allowed only when that receiver is the
    -- authenticated user performing this settlement.
    IF EXISTS (
        SELECT 1
        FROM public.cloud_group_expenses e
        JOIN public.cloud_group_expense_splits s
          ON s.expense_id = e.id
         AND s.group_id = e.group_id
        JOIN public.cloud_group_members m
          ON m.id = s.member_id
         AND m.group_id = e.group_id
        WHERE e.id = v_expense_id
          AND lower(btrim(e.title)) = 'settled'
          AND m.user_id IS DISTINCT FROM auth.uid()
          AND m.allow_settlement_by_others IS DISTINCT FROM TRUE
    ) THEN
        RAISE EXCEPTION
            'Settlement not allowed: the selected receiver has disabled settlement permission.';
    END IF;

    RETURN NULL;
END;
$function$;

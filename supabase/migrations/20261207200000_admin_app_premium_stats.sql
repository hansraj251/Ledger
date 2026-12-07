BEGIN;

CREATE OR REPLACE FUNCTION public.admin_online_user_stats()
RETURNS TABLE (
    total_users bigint,
    total_premium_users bigint
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, public
AS $$
BEGIN
    IF NOT public.is_property_admin() THEN
        RAISE EXCEPTION 'Not authorized'
            USING ERRCODE = '42501';
    END IF;

    RETURN QUERY
    SELECT
        (SELECT count(*) FROM auth.users),
        (
            SELECT count(DISTINCT p.user_id)
            FROM public.marketplace_purchases p
            WHERE
                p.product_id = 'ledger_premium_yearly'
                AND p.entitlement_type = 'subscription'
                AND p.status IN ('active', 'grace_period', 'canceled')
                AND p.expires_at > now()
        );
END;
$$;

REVOKE ALL ON FUNCTION public.admin_online_user_stats()
FROM PUBLIC, anon;

GRANT EXECUTE ON FUNCTION public.admin_online_user_stats()
TO authenticated;

COMMIT;

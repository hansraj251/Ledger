-- Replace private marketplace SECURITY DEFINER views with narrowly authorized RPCs.
-- Each function checks the caller on the server and returns only that caller's
-- rows, or all rows only after a positive marketplace-admin check.

BEGIN;

DROP VIEW IF EXISTS public.property_my_listings;
DROP VIEW IF EXISTS public.property_admin_listings;
DROP VIEW IF EXISTS public.service_my_businesses;
DROP VIEW IF EXISTS public.service_my_listings;
DROP VIEW IF EXISTS public.service_admin_businesses;
DROP VIEW IF EXISTS public.service_admin_listings;

CREATE FUNCTION public.property_my_listings()
RETURNS SETOF public.properties
LANGUAGE sql STABLE SECURITY DEFINER
SET search_path = pg_catalog, public, auth
AS $$
    SELECT p.* FROM public.properties AS p
    WHERE auth.uid() IS NOT NULL AND p.publisher_user_id = auth.uid();
$$;

CREATE FUNCTION public.property_admin_listings(p_status text DEFAULT NULL)
RETURNS SETOF public.properties
LANGUAGE plpgsql STABLE SECURITY DEFINER
SET search_path = pg_catalog, public, auth
AS $$
BEGIN
    IF auth.uid() IS NULL OR NOT public.is_property_admin() THEN
        RAISE EXCEPTION 'Not authorized to access property administration'
            USING ERRCODE = '42501';
    END IF;
    RETURN QUERY
    SELECT p.* FROM public.properties AS p
    WHERE p_status IS NULL OR p.status = p_status;
END;
$$;

CREATE FUNCTION public.service_my_businesses()
RETURNS SETOF public.service_businesses
LANGUAGE sql STABLE SECURITY DEFINER
SET search_path = pg_catalog, public, auth
AS $$
    SELECT b.* FROM public.service_businesses AS b
    WHERE auth.uid() IS NOT NULL AND b.owner_user_id = auth.uid();
$$;

CREATE FUNCTION public.service_my_listings()
RETURNS SETOF public.service_listings
LANGUAGE sql STABLE SECURITY DEFINER
SET search_path = pg_catalog, public, auth
AS $$
    SELECT s.* FROM public.service_listings AS s
    WHERE auth.uid() IS NOT NULL AND s.owner_user_id = auth.uid();
$$;

CREATE FUNCTION public.service_admin_businesses()
RETURNS SETOF public.service_businesses
LANGUAGE plpgsql STABLE SECURITY DEFINER
SET search_path = pg_catalog, public, auth
AS $$
BEGIN
    IF auth.uid() IS NULL OR NOT public.is_service_admin() THEN
        RAISE EXCEPTION 'Not authorized to access service administration'
            USING ERRCODE = '42501';
    END IF;
    RETURN QUERY SELECT b.* FROM public.service_businesses AS b;
END;
$$;

CREATE FUNCTION public.service_admin_listings(p_status text DEFAULT NULL)
RETURNS SETOF public.service_listings
LANGUAGE plpgsql STABLE SECURITY DEFINER
SET search_path = pg_catalog, public, auth
AS $$
BEGIN
    IF auth.uid() IS NULL OR NOT public.is_service_admin() THEN
        RAISE EXCEPTION 'Not authorized to access service administration'
            USING ERRCODE = '42501';
    END IF;
    RETURN QUERY
    SELECT s.* FROM public.service_listings AS s
    WHERE s.deleted_at IS NULL
      AND (p_status IS NULL OR s.status = p_status)
    ORDER BY s.created_at ASC;
END;
$$;

REVOKE ALL ON FUNCTION public.property_my_listings() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.property_admin_listings(text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.service_my_businesses() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.service_my_listings() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.service_admin_businesses() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.service_admin_listings(text) FROM PUBLIC, anon;

GRANT EXECUTE ON FUNCTION public.property_my_listings() TO authenticated;
GRANT EXECUTE ON FUNCTION public.property_admin_listings(text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.service_my_businesses() TO authenticated;
GRANT EXECUTE ON FUNCTION public.service_my_listings() TO authenticated;
GRANT EXECUTE ON FUNCTION public.service_admin_businesses() TO authenticated;
GRANT EXECUTE ON FUNCTION public.service_admin_listings(text) TO authenticated;

COMMIT;

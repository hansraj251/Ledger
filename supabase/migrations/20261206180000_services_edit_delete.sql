-- Services Marketplace: owner edit + safe soft-delete support
-- Does not physically delete Storage objects or service records.
BEGIN;

ALTER TABLE public.service_businesses
  ADD COLUMN IF NOT EXISTS deleted_at timestamptz;
ALTER TABLE public.service_listings
  ADD COLUMN IF NOT EXISTS deleted_at timestamptz;

CREATE INDEX IF NOT EXISTS service_businesses_deleted_at_idx
  ON public.service_businesses(owner_user_id, deleted_at);
CREATE INDEX IF NOT EXISTS service_listings_deleted_at_idx
  ON public.service_listings(owner_user_id, deleted_at);

CREATE OR REPLACE FUNCTION public.service_is_public_active(p_id uuid)
RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
  SELECT EXISTS (
    SELECT 1
    FROM public.service_listings s
    JOIN public.service_businesses b ON b.id=s.business_id
    WHERE s.id=p_id
      AND s.status='active'
      AND b.status='approved'
      AND s.deleted_at IS NULL
      AND b.deleted_at IS NULL
      AND (s.expires_at IS NULL OR s.expires_at>now())
  );
$$;

CREATE OR REPLACE VIEW public.service_public_businesses
WITH (security_barrier=true) AS
SELECT b.id,b.business_name,b.business_description,b.business_type,b.website_url,
       b.country,b.state,b.city,b.locality,b.created_at
FROM public.service_businesses b
WHERE b.status='approved' AND b.deleted_at IS NULL;

CREATE OR REPLACE VIEW public.service_public_listings
WITH (security_barrier=true) AS
SELECT s.id,s.business_id,b.business_name,s.category_slug,c.name AS category_name,
       s.service_name,s.description,s.pricing_type,s.price,s.price_unit,s.currency_code,
       s.service_mode,s.country,s.state,s.city,s.locality,s.service_radius_km,
       s.created_at,s.updated_at,s.expires_at
FROM public.service_listings s
JOIN public.service_businesses b ON b.id=s.business_id
JOIN public.service_categories c ON c.slug=s.category_slug
WHERE s.status='active'
  AND b.status='approved'
  AND s.deleted_at IS NULL
  AND b.deleted_at IS NULL
  AND c.is_active=true
  AND (s.expires_at IS NULL OR s.expires_at>now());

CREATE OR REPLACE VIEW public.service_my_businesses
WITH (security_barrier=true) AS
SELECT b.* FROM public.service_businesses b WHERE b.owner_user_id=auth.uid();

CREATE OR REPLACE VIEW public.service_my_listings
WITH (security_barrier=true) AS
SELECT s.* FROM public.service_listings s WHERE s.owner_user_id=auth.uid();

CREATE OR REPLACE VIEW public.service_admin_businesses
WITH (security_barrier=true) AS
SELECT b.* FROM public.service_businesses b
WHERE public.is_service_admin() AND b.deleted_at IS NULL;

CREATE OR REPLACE VIEW public.service_admin_listings
WITH (security_barrier=true) AS
SELECT s.* FROM public.service_listings s
WHERE public.is_service_admin() AND s.deleted_at IS NULL;

-- Archived records cannot be edited or re-submitted by their owner.
CREATE OR REPLACE FUNCTION public.service_business_is_owned(p_id uuid)
RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
  SELECT auth.uid() IS NOT NULL AND EXISTS (
    SELECT 1 FROM public.service_businesses b
    WHERE b.id=p_id AND b.owner_user_id=auth.uid() AND b.deleted_at IS NULL
  );
$$;

CREATE OR REPLACE FUNCTION public.service_owner_can_edit_images(p_id uuid)
RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
  SELECT auth.uid() IS NOT NULL AND EXISTS (
    SELECT 1 FROM public.service_listings s
    WHERE s.id=p_id AND s.owner_user_id=auth.uid()
      AND s.deleted_at IS NULL
      AND s.status IN ('draft','pending_approval','rejected','paused','expired')
  );
$$;

CREATE OR REPLACE FUNCTION public.service_owner_can_change_images(p_id uuid)
RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
  SELECT auth.uid() IS NOT NULL AND EXISTS (
    SELECT 1 FROM public.service_listings s
    WHERE s.id=p_id AND s.owner_user_id=auth.uid()
      AND s.deleted_at IS NULL
      AND s.status IN ('draft','pending_approval','rejected','paused','expired','active')
  );
$$;

CREATE OR REPLACE FUNCTION public.prevent_service_archived_mutation()
RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
BEGIN
  IF OLD.deleted_at IS NOT NULL
     AND coalesce(auth.role(),'') <> 'service_role'
     AND NOT public.is_service_admin()
     AND (to_jsonb(NEW)-'updated_at') IS DISTINCT FROM (to_jsonb(OLD)-'updated_at') THEN
    RAISE EXCEPTION 'Archived business or service cannot be modified';
  END IF;
  RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION public.prevent_service_archived_mutation() FROM PUBLIC,anon,authenticated;

DROP TRIGGER IF EXISTS trg_prevent_archived_business_mutation ON public.service_businesses;
CREATE TRIGGER trg_prevent_archived_business_mutation
BEFORE UPDATE ON public.service_businesses
FOR EACH ROW EXECUTE FUNCTION public.prevent_service_archived_mutation();

DROP TRIGGER IF EXISTS trg_prevent_archived_listing_mutation ON public.service_listings;
CREATE TRIGGER trg_prevent_archived_listing_mutation
BEFORE UPDATE ON public.service_listings
FOR EACH ROW EXECUTE FUNCTION public.prevent_service_archived_mutation();

CREATE OR REPLACE FUNCTION public.service_owner_delete_business(p_id uuid)
RETURNS boolean
LANGUAGE plpgsql SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
DECLARE v_rows integer;
BEGIN
  IF auth.uid() IS NULL THEN
    RAISE EXCEPTION 'Authentication required';
  END IF;

  UPDATE public.service_businesses
  SET deleted_at=now(), status='paused', updated_at=now()
  WHERE id=p_id
    AND owner_user_id=auth.uid()
    AND deleted_at IS NULL;

  GET DIAGNOSTICS v_rows = ROW_COUNT;
  IF v_rows=0 THEN
    RAISE EXCEPTION 'Business not found, already removed, or not owned by you';
  END IF;

  -- Archive all services under this business in the same transaction.
  UPDATE public.service_listings
  SET deleted_at=now(), status='paused', updated_at=now()
  WHERE business_id=p_id
    AND owner_user_id=auth.uid()
    AND deleted_at IS NULL;

  RETURN true;
END;
$$;

CREATE OR REPLACE FUNCTION public.service_owner_delete_listing(p_id uuid)
RETURNS boolean
LANGUAGE plpgsql SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
DECLARE v_rows integer;
BEGIN
  IF auth.uid() IS NULL THEN
    RAISE EXCEPTION 'Authentication required';
  END IF;

  UPDATE public.service_listings
  SET deleted_at=now(), status='paused', updated_at=now()
  WHERE id=p_id
    AND owner_user_id=auth.uid()
    AND deleted_at IS NULL;

  GET DIAGNOSTICS v_rows = ROW_COUNT;
  IF v_rows=0 THEN
    RAISE EXCEPTION 'Service not found, already removed, or not owned by you';
  END IF;

  RETURN true;
END;
$$;

REVOKE ALL ON FUNCTION public.service_owner_delete_business(uuid) FROM PUBLIC,anon;
REVOKE ALL ON FUNCTION public.service_owner_delete_listing(uuid) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.service_owner_delete_business(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.service_owner_delete_listing(uuid) TO authenticated;

COMMENT ON COLUMN public.service_businesses.deleted_at IS
  'Soft-delete timestamp. Archived businesses are hidden from public marketplace; records and media are retained.';
COMMENT ON COLUMN public.service_listings.deleted_at IS
  'Soft-delete timestamp. Archived services are hidden from public marketplace; records and media are retained.';

COMMIT;

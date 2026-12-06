BEGIN;

-- 1. Business Profile no longer requires address or location.
-- Keep legacy columns for schema compatibility, but make state/city nullable.
ALTER TABLE public.service_businesses
    ALTER COLUMN state DROP NOT NULL,
    ALTER COLUMN city DROP NOT NULL,
    ALTER COLUMN status SET DEFAULT 'approved';

-- 2. Remove Business-level approval and auto-pause triggers.
-- Service Listing moderation remains independent and unchanged.
DROP TRIGGER IF EXISTS trg_enforce_service_business_moderation
    ON public.service_businesses;

DROP TRIGGER IF EXISTS trg_pause_services_when_business_unapproved
    ON public.service_businesses;

-- 3. Remove the obsolete Business location index.
DROP INDEX IF EXISTS public.service_businesses_location_idx;

-- 4. Normalize active Business records and clear legacy Business locations.
-- Archived records are intentionally untouched to preserve archive immutability.
UPDATE public.service_businesses
SET country = 'India',
    state = NULL,
    city = NULL,
    locality = NULL,
    pincode = NULL,
    latitude = NULL,
    longitude = NULL,
    status = 'approved',
    rejection_reason = NULL,
    reviewed_by = NULL,
    reviewed_at = NULL,
    updated_at = now()
WHERE deleted_at IS NULL;

-- 5. Business Profile public view.
-- Preserve the existing column order/types for dependent clients.
CREATE OR REPLACE VIEW public.service_public_businesses
WITH (security_barrier=true) AS
SELECT
    b.id,
    b.business_name,
    b.business_description,
    b.business_type,
    b.website_url,
    b.country,
    NULL::text AS state,
    NULL::text AS city,
    NULL::text AS locality,
    b.created_at
FROM public.service_businesses b
WHERE b.deleted_at IS NULL;

-- 6. Business approval is no longer part of public listing eligibility.
-- Service status, category, expiry and archive checks remain mandatory.
CREATE OR REPLACE FUNCTION public.service_is_public_active(p_id uuid)
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
    SELECT EXISTS (
        SELECT 1
        FROM public.service_listings s
        JOIN public.service_businesses b ON b.id=s.business_id
        JOIN public.service_categories c ON c.slug=s.category_slug
        WHERE s.id=p_id
          AND s.status='active'
          AND c.is_active=true
          AND s.deleted_at IS NULL
          AND b.deleted_at IS NULL
          AND (s.expires_at IS NULL OR s.expires_at>now())
    );
$$;

-- 7. Public Service Listings no longer depend on Business approval.
CREATE OR REPLACE VIEW public.service_public_listings
WITH (security_barrier=true) AS
SELECT
    s.id,
    s.business_id,
    b.business_name,
    s.category_slug,
    c.name AS category_name,
    s.service_name,
    s.description,
    s.pricing_type,
    s.price,
    s.price_unit,
    s.currency_code,
    s.service_mode,
    s.country,
    s.state,
    s.city,
    s.locality,
    s.service_radius_km,
    s.created_at,
    s.updated_at,
    s.expires_at
FROM public.service_listings s
JOIN public.service_businesses b ON b.id=s.business_id
JOIN public.service_categories c ON c.slug=s.category_slug
WHERE s.status='active'
  AND s.deleted_at IS NULL
  AND b.deleted_at IS NULL
  AND c.is_active=true
  AND (s.expires_at IS NULL OR s.expires_at>now());

-- 8. Nearby search: retain service location and radius checks.
CREATE OR REPLACE FUNCTION public.service_search_nearby(
    p_latitude double precision,
    p_longitude double precision,
    p_radius_km numeric DEFAULT 25,
    p_category_slug text DEFAULT NULL
)
RETURNS TABLE(
    service_id uuid,
    business_id uuid,
    business_name text,
    category_slug text,
    category_name text,
    service_name text,
    description text,
    pricing_type text,
    price numeric,
    price_unit text,
    currency_code text,
    service_mode text,
    country text,
    state text,
    city text,
    locality text,
    service_radius_km numeric,
    distance_km numeric,
    created_at timestamptz,
    cover_storage_path text
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
    WITH candidates AS (
        SELECT
            s.*,
            b.business_name,
            c.name AS category_name,
            6371.0088 * 2 * asin(sqrt(LEAST(1.0,GREATEST(0.0,
                power(sin(radians(s.latitude-p_latitude)/2),2)
                + cos(radians(p_latitude))*cos(radians(s.latitude))
                * power(sin(radians(s.longitude-p_longitude)/2),2)
            )))) AS calculated_distance_km
        FROM public.service_listings s
        JOIN public.service_businesses b ON b.id=s.business_id
        JOIN public.service_categories c ON c.slug=s.category_slug
        WHERE p_latitude BETWEEN -90 AND 90
          AND p_longitude BETWEEN -180 AND 180
          AND p_radius_km BETWEEN 1 AND 100
          AND s.status='active'
          AND c.is_active=true
          AND s.deleted_at IS NULL
          AND b.deleted_at IS NULL
          AND s.service_mode<>'online'
          AND s.latitude IS NOT NULL
          AND s.longitude IS NOT NULL
          AND (p_category_slug IS NULL OR s.category_slug=p_category_slug)
          AND s.latitude BETWEEN
              p_latitude-(p_radius_km::double precision/110.574)
              AND p_latitude+(p_radius_km::double precision/110.574)
          AND s.longitude BETWEEN
              p_longitude-(p_radius_km::double precision/
                  (111.320*GREATEST(abs(cos(radians(p_latitude))),0.01)))
              AND p_longitude+(p_radius_km::double precision/
                  (111.320*GREATEST(abs(cos(radians(p_latitude))),0.01)))
          AND (s.expires_at IS NULL OR s.expires_at>now())
    )
    SELECT
        c.id,
        c.business_id,
        c.business_name,
        c.category_slug,
        c.category_name,
        c.service_name,
        c.description,
        c.pricing_type,
        c.price,
        c.price_unit,
        c.currency_code,
        c.service_mode,
        c.country,
        c.state,
        c.city,
        c.locality,
        c.service_radius_km,
        round(c.calculated_distance_km::numeric,1),
        c.created_at,
        img.storage_path
    FROM candidates c
    LEFT JOIN LATERAL (
        SELECT si.storage_path
        FROM public.service_images si
        WHERE si.service_id=c.id
        ORDER BY si.is_cover DESC,si.display_order,si.created_at
        LIMIT 1
    ) img ON true
    WHERE c.calculated_distance_km<=p_radius_km::double precision
      AND (
          c.service_mode<>'at_customer'
          OR c.service_radius_km::double precision>=c.calculated_distance_km
      )
    ORDER BY c.calculated_distance_km ASC,c.created_at DESC;
$$;

REVOKE ALL ON FUNCTION
    public.service_search_nearby(double precision,double precision,numeric,text)
    FROM PUBLIC;

GRANT EXECUTE ON FUNCTION
    public.service_search_nearby(double precision,double precision,numeric,text)
    TO anon,authenticated;

-- 9. Service submission: Business approval is no longer required.
-- Ownership, archive and service-image checks remain mandatory.
CREATE OR REPLACE FUNCTION public.service_submit_for_review(p_id uuid)
RETURNS public.service_listings
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
DECLARE
    v public.service_listings;
BEGIN
    IF auth.uid() IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM public.service_listings s
        JOIN public.service_businesses b ON b.id=s.business_id
        WHERE s.id=p_id
          AND s.owner_user_id=auth.uid()
          AND b.owner_user_id=auth.uid()
          AND s.deleted_at IS NULL
          AND b.deleted_at IS NULL
          AND s.status IN ('draft','rejected','paused','expired')
    ) THEN
        RAISE EXCEPTION 'Service or Business not found, or service is not eligible';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM public.service_images i WHERE i.service_id=p_id
    )
    OR NOT EXISTS (
        SELECT 1 FROM public.service_images i
        WHERE i.service_id=p_id AND i.is_cover
    ) THEN
        RAISE EXCEPTION 'At least one service photo and a cover photo are required';
    END IF;

    UPDATE public.service_listings
    SET status='pending_approval',
        reviewed_by=NULL,
        reviewed_at=NULL,
        rejection_reason=NULL,
        updated_at=now()
    WHERE id=p_id
      AND owner_user_id=auth.uid()
      AND deleted_at IS NULL
    RETURNING * INTO v;

    IF v.id IS NULL THEN
        RAISE EXCEPTION 'Service could not be submitted';
    END IF;

    RETURN v;
END;
$$;

-- 10. Admin approval remains mandatory for each Service Listing.
-- Only the Business approval dependency is removed.
CREATE OR REPLACE FUNCTION public.service_admin_review_listing(
    p_id uuid,
    p_decision text,
    p_reason text DEFAULT NULL
)
RETURNS public.service_listings
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
DECLARE
    v public.service_listings;
BEGIN
    IF auth.uid() IS NULL OR NOT public.is_service_admin() THEN
        RAISE EXCEPTION 'Service administrator permission required';
    END IF;

    IF p_decision IS NULL OR p_decision NOT IN ('approve','reject') THEN
        RAISE EXCEPTION 'Invalid decision';
    END IF;

    IF p_decision='reject'
       AND length(btrim(coalesce(p_reason,'')))<5 THEN
        RAISE EXCEPTION 'Rejection reason required';
    END IF;

    IF p_decision='approve' AND (
        NOT EXISTS (
            SELECT 1 FROM public.service_images i
            WHERE i.service_id=p_id
        )
        OR NOT EXISTS (
            SELECT 1 FROM public.service_images i
            WHERE i.service_id=p_id AND i.is_cover
        )
        OR NOT EXISTS (
            SELECT 1
            FROM public.service_listings s
            JOIN public.service_businesses b ON b.id=s.business_id
            WHERE s.id=p_id
              AND s.deleted_at IS NULL
              AND b.deleted_at IS NULL
        )
    ) THEN
        RAISE EXCEPTION 'Active Business and cover service photo required';
    END IF;

    UPDATE public.service_listings
    SET status=CASE
            WHEN p_decision='approve' THEN 'active'
            ELSE 'rejected'
        END,
        reviewed_by=auth.uid(),
        reviewed_at=now(),
        expires_at=CASE
            WHEN p_decision='approve' THEN now()+interval '90 days'
            ELSE expires_at
        END,
        rejection_reason=CASE
            WHEN p_decision='reject' THEN left(btrim(p_reason),1000)
            ELSE NULL
        END,
        updated_at=now()
    WHERE id=p_id
      AND status='pending_approval'
      AND deleted_at IS NULL
    RETURNING * INTO v;

    IF v.id IS NULL THEN
        RAISE EXCEPTION 'Service not found or not awaiting approval';
    END IF;

    RETURN v;
END;
$$;

-- 11. Disable obsolete Business approval RPCs.
REVOKE ALL ON FUNCTION
    public.service_business_submit_for_review(uuid)
    FROM PUBLIC,anon,authenticated;

REVOKE ALL ON FUNCTION
    public.service_admin_review_business(uuid,text,text)
    FROM PUBLIC,anon,authenticated;

-- 12. Chat availability depends on the Service Listing, not Business approval.
CREATE OR REPLACE FUNCTION public.service_open_chat(p_service_id uuid)
RETURNS uuid
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path=pg_catalog,auth,public
AS $$
DECLARE
    v_me uuid:=auth.uid();
    v_owner uuid;
    v_business uuid;
    v_conversation uuid;
    v_chat_result jsonb;
BEGIN
    IF v_me IS NULL THEN
        RAISE EXCEPTION 'Login required to enquire';
    END IF;

    SELECT s.owner_user_id,s.business_id
    INTO v_owner,v_business
    FROM public.service_listings s
    JOIN public.service_businesses b ON b.id=s.business_id
    JOIN public.service_categories c ON c.slug=s.category_slug
    WHERE s.id=p_service_id
      AND s.status='active'
      AND s.deleted_at IS NULL
      AND b.deleted_at IS NULL
      AND c.is_active=true
      AND (s.expires_at IS NULL OR s.expires_at>now());

    IF v_owner IS NULL THEN
        RAISE EXCEPTION 'Service is not available';
    END IF;

    IF v_owner=v_me THEN
        RAISE EXCEPTION 'Cannot enquire about your own service';
    END IF;

    PERFORM pg_advisory_xact_lock(
        hashtextextended(p_service_id::text||':'||v_me::text,0)
    );

    IF EXISTS (
        SELECT 1
        FROM public.chat_user_blocks b
        WHERE (b.blocker_id=v_me AND b.blocked_id=v_owner)
           OR (b.blocker_id=v_owner AND b.blocked_id=v_me)
    ) THEN
        RAISE EXCEPTION 'This user is unavailable for chat';
    END IF;

    v_chat_result := public.chat_open_direct(v_owner);
    v_conversation := (v_chat_result->>'conversation_id')::uuid;

    IF v_conversation IS NULL THEN
        RAISE EXCEPTION 'Unable to open Ledger Chat conversation';
    END IF;

    INSERT INTO public.service_chat_threads(
        service_id,business_id,conversation_id,
        requester_user_id,owner_user_id,created_at
    )
    VALUES(
        p_service_id,v_business,v_conversation,
        v_me,v_owner,now()
    )
    ON CONFLICT(service_id,requester_user_id) DO UPDATE
    SET business_id=EXCLUDED.business_id,
        conversation_id=EXCLUDED.conversation_id,
        owner_user_id=EXCLUDED.owner_user_id,
        created_at=EXCLUDED.created_at;

    RETURN v_conversation;
END;
$$;

-- Keep the existing public access grants.
GRANT SELECT ON public.service_public_businesses,
                public.service_public_listings,
                public.service_public_images
TO anon,authenticated;

GRANT EXECUTE ON FUNCTION public.service_is_public_active(uuid)
TO anon,authenticated;

GRANT EXECUTE ON FUNCTION public.service_open_chat(uuid)
TO authenticated;


-- 13. Protect Business Profile system fields without Business approval workflow.
CREATE OR REPLACE FUNCTION public.protect_service_business_profile()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
BEGIN
    IF coalesce(auth.role(),'') = 'service_role'
       OR public.is_service_admin() THEN
        RETURN NEW;
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF auth.uid() IS NULL THEN
            RAISE EXCEPTION 'Authentication required';
        END IF;

        NEW.owner_user_id := auth.uid();
        NEW.country := 'India';
        NEW.state := NULL;
        NEW.city := NULL;
        NEW.locality := NULL;
        NEW.pincode := NULL;
        NEW.latitude := NULL;
        NEW.longitude := NULL;
        NEW.status := 'approved';
        NEW.rejection_reason := NULL;
        NEW.reviewed_by := NULL;
        NEW.reviewed_at := NULL;
        NEW.deleted_at := NULL;
        NEW.created_at := now();
        NEW.updated_at := now();

        RETURN NEW;
    END IF;

    IF auth.uid() IS NULL
       OR OLD.owner_user_id IS DISTINCT FROM auth.uid()
       OR NEW.owner_user_id IS DISTINCT FROM OLD.owner_user_id THEN
        RAISE EXCEPTION 'Business ownership cannot be changed';
    END IF;

    IF OLD.deleted_at IS NOT NULL THEN
        RAISE EXCEPTION 'Archived business cannot be modified';
    END IF;

    IF NEW.id IS DISTINCT FROM OLD.id
       OR NEW.country IS DISTINCT FROM OLD.country
       OR NEW.state IS DISTINCT FROM OLD.state
       OR NEW.city IS DISTINCT FROM OLD.city
       OR NEW.locality IS DISTINCT FROM OLD.locality
       OR NEW.pincode IS DISTINCT FROM OLD.pincode
       OR NEW.latitude IS DISTINCT FROM OLD.latitude
       OR NEW.longitude IS DISTINCT FROM OLD.longitude
       OR NEW.created_at IS DISTINCT FROM OLD.created_at
       OR NEW.rejection_reason IS DISTINCT FROM OLD.rejection_reason
       OR NEW.reviewed_by IS DISTINCT FROM OLD.reviewed_by
       OR NEW.reviewed_at IS DISTINCT FROM OLD.reviewed_at THEN
        RAISE EXCEPTION 'Business system fields cannot be modified';
    END IF;

    IF NEW.deleted_at IS DISTINCT FROM OLD.deleted_at THEN
        IF NEW.deleted_at IS NULL
           OR NEW.status <> 'paused' THEN
            RAISE EXCEPTION 'Use the business archive operation';
        END IF;
    ELSIF NEW.status IS DISTINCT FROM OLD.status THEN
        RAISE EXCEPTION 'Business status cannot be modified';
    END IF;

    NEW.updated_at := now();
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION public.protect_service_business_profile()
FROM PUBLIC,anon,authenticated;

DROP TRIGGER IF EXISTS trg_protect_service_business_profile
ON public.service_businesses;

CREATE TRIGGER trg_protect_service_business_profile
BEFORE INSERT OR UPDATE ON public.service_businesses
FOR EACH ROW
EXECUTE FUNCTION public.protect_service_business_profile();

-- Archive remains available only through the existing owner RPC.
-- SECURITY DEFINER allows this RPC to perform the protected archive update.
CREATE OR REPLACE FUNCTION public.service_owner_delete_business(p_id uuid)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
DECLARE
    v_rows integer;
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

    UPDATE public.service_listings
    SET deleted_at=now(), status='paused', updated_at=now()
    WHERE business_id=p_id
      AND owner_user_id=auth.uid()
      AND deleted_at IS NULL;

    RETURN true;
END;
$$;


-- Restrict direct owner updates to Business Profile fields only.
-- SECURITY DEFINER archive RPC retains its owner-level table privileges.
REVOKE UPDATE ON public.service_businesses FROM authenticated;
GRANT UPDATE (
    business_name,
    business_description,
    business_type,
    website_url
) ON public.service_businesses TO authenticated;

COMMIT;

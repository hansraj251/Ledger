-- Align Ledger: move public marketplace views to SECURITY INVOKER.
-- Scope: public read-only views only. Owner/admin views are intentionally unchanged
-- and will be migrated together with their Android RPC replacements in a later phase.
--
-- This migration preserves existing public projections and applies least-privilege
-- column grants plus explicit public-read RLS policies on the underlying tables.

BEGIN;

-- ---------------------------------------------------------------------------
-- 1. Enable SECURITY INVOKER while retaining SECURITY BARRIER.
-- ---------------------------------------------------------------------------

ALTER VIEW public.property_public_listings
    SET (security_barrier = true, security_invoker = true);
ALTER VIEW public.property_public_images
    SET (security_barrier = true, security_invoker = true);

ALTER VIEW public.service_public_businesses
    SET (security_barrier = true, security_invoker = true);
ALTER VIEW public.service_public_listings
    SET (security_barrier = true, security_invoker = true);
ALTER VIEW public.service_public_images
    SET (security_barrier = true, security_invoker = true);
ALTER VIEW public.service_public_reviews
    SET (security_barrier = true, security_invoker = true);
ALTER VIEW public.service_public_review_summary
    SET (security_barrier = true, security_invoker = true);

-- ---------------------------------------------------------------------------
-- 2. Public-read RLS policies required by invoker views.
--    Existing owner/admin policies remain in place.
-- ---------------------------------------------------------------------------

DROP POLICY IF EXISTS property_images_public_active_select
    ON public.property_images;
CREATE POLICY property_images_public_active_select
    ON public.property_images
    FOR SELECT TO anon
    USING (public.property_is_public_active(property_id));

DROP POLICY IF EXISTS service_businesses_public_select
    ON public.service_businesses;
CREATE POLICY service_businesses_public_select
    ON public.service_businesses
    FOR SELECT TO anon, authenticated
    USING (deleted_at IS NULL);

DROP POLICY IF EXISTS service_images_public_select
    ON public.service_images;
CREATE POLICY service_images_public_select
    ON public.service_images
    FOR SELECT TO anon
    USING (public.service_is_public_active(service_id));

DROP POLICY IF EXISTS service_reviews_public_select
    ON public.service_reviews;
CREATE POLICY service_reviews_public_select
    ON public.service_reviews
    FOR SELECT TO anon, authenticated
    USING (public.service_is_public_active(service_id));

-- ---------------------------------------------------------------------------
-- 3. Least-privilege column SELECT grants for the public projections.
--    No publisher/owner UUID, exact coordinates, PIN, moderation, or reviewer
--    user ID columns are granted by this migration.
-- ---------------------------------------------------------------------------

GRANT SELECT (
    id,
    publisher_type,
    agency_name,
    listing_type,
    property_category,
    property_type,
    title,
    description,
    price,
    currency_code,
    security_deposit,
    maintenance_charges,
    is_price_negotiable,
    area,
    area_unit,
    bedrooms,
    bathrooms,
    furnishing,
    parking_available,
    floor_number,
    property_age_years,
    available_from,
    country,
    state,
    city,
    locality,
    created_at,
    updated_at,
    expires_at,
    status
) ON public.properties TO anon, authenticated;

GRANT SELECT (
    property_id,
    storage_path,
    display_order,
    is_cover
) ON public.property_images TO anon;

GRANT SELECT (
    id,
    business_name,
    business_description,
    business_type,
    website_url,
    country,
    created_at,
    deleted_at
) ON public.service_businesses TO anon, authenticated;

GRANT SELECT (
    id,
    business_id,
    category_slug,
    service_name,
    description,
    pricing_type,
    price,
    price_unit,
    currency_code,
    service_mode,
    country,
    state,
    city,
    locality,
    service_radius_km,
    created_at,
    updated_at,
    expires_at,
    youtube_video_ids,
    status,
    deleted_at
) ON public.service_listings TO anon, authenticated;

-- service_categories already has SELECT access for anon/authenticated.
-- Reassert only the columns used by the public service listing view.
GRANT SELECT (slug, name, is_active)
    ON public.service_categories TO anon, authenticated;

GRANT SELECT (
    service_id,
    storage_path,
    display_order,
    is_cover
) ON public.service_images TO anon;

GRANT SELECT (
    id,
    service_id,
    reviewer_name,
    rating,
    review_text,
    created_at,
    updated_at
) ON public.service_reviews TO anon, authenticated;

COMMIT;

-- ---------------------------------------------------------------------------
-- 4. Post-migration verification.
--    Run separately after applying this migration.
-- ---------------------------------------------------------------------------
-- SELECT c.relname AS view_name,
--        c.reloptions
-- FROM pg_class c
-- JOIN pg_namespace n ON n.oid = c.relnamespace
-- WHERE n.nspname = 'public'
--   AND c.relkind = 'v'
--   AND c.relname IN (
--       'property_public_listings',
--       'property_public_images',
--       'service_public_businesses',
--       'service_public_listings',
--       'service_public_images',
--       'service_public_reviews',
--       'service_public_review_summary'
--   )
-- ORDER BY c.relname;
--
-- SELECT tablename, policyname, roles, cmd, qual
-- FROM pg_policies
-- WHERE schemaname = 'public'
--   AND policyname IN (
--       'property_images_public_active_select',
--       'service_businesses_public_select',
--       'service_images_public_select',
--       'service_reviews_public_select'
--   )
-- ORDER BY tablename, policyname;

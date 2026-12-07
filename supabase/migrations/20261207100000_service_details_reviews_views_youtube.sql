-- Service Details enhancements: public GPS pin, YouTube videos, enquiry-verified reviews and unique views.
-- Exact GPS is exposed only for a currently public service or to its owner.
-- View records are unique per authenticated viewer and service.

BEGIN;

ALTER TABLE public.service_listings
    ADD COLUMN IF NOT EXISTS youtube_video_ids text[] NOT NULL DEFAULT '{}'::text[];

CREATE OR REPLACE FUNCTION public.service_youtube_video_ids_valid(p_ids text[])
RETURNS boolean
LANGUAGE sql
IMMUTABLE
SET search_path=pg_catalog
AS $$
    SELECT coalesce(cardinality(p_ids), 0) <= 5
       AND NOT EXISTS (
           SELECT 1
           FROM unnest(coalesce(p_ids, '{}'::text[])) AS ids(video_id)
           WHERE video_id !~ '^[A-Za-z0-9_-]{11}$'
       )
       AND cardinality(coalesce(p_ids, '{}'::text[])) =
           (SELECT count(DISTINCT video_id)
            FROM unnest(coalesce(p_ids, '{}'::text[])) AS ids(video_id));
$$;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conrelid = 'public.service_listings'::regclass
          AND conname = 'service_listings_youtube_video_ids_check'
    ) THEN
        ALTER TABLE public.service_listings
            ADD CONSTRAINT service_listings_youtube_video_ids_check
            CHECK (public.service_youtube_video_ids_valid(youtube_video_ids));
    END IF;
END;
$$;

COMMENT ON COLUMN public.service_listings.youtube_video_ids IS
    'Up to five validated YouTube video IDs; arbitrary URLs or HTML are never stored.';

-- Append the YouTube IDs without exposing owner IDs or private coordinates.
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
    s.expires_at,
    s.youtube_video_ids
FROM public.service_listings s
JOIN public.service_businesses b ON b.id=s.business_id
JOIN public.service_categories c ON c.slug=s.category_slug
WHERE s.status='active'
  AND s.deleted_at IS NULL
  AND b.deleted_at IS NULL
  AND c.is_active=true
  AND (s.expires_at IS NULL OR s.expires_at>now());

CREATE OR REPLACE VIEW public.service_my_listings
WITH (security_barrier=true) AS
SELECT s.* FROM public.service_listings s WHERE s.owner_user_id=auth.uid();

CREATE OR REPLACE VIEW public.service_admin_listings
WITH (security_barrier=true) AS
SELECT s.* FROM public.service_listings s WHERE public.is_service_admin() AND s.deleted_at IS NULL;

GRANT SELECT ON public.service_public_listings TO anon, authenticated;
GRANT SELECT ON public.service_my_listings, public.service_admin_listings TO authenticated;

-- Exact GPS: public for active listings as explicitly requested; private otherwise.
CREATE OR REPLACE FUNCTION public.service_get_location(p_service_id uuid)
RETURNS TABLE(latitude double precision, longitude double precision)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
    SELECT s.latitude, s.longitude
    FROM public.service_listings s
    WHERE s.id=p_service_id
      AND s.service_mode <> 'online'
      AND s.latitude IS NOT NULL
      AND s.longitude IS NOT NULL
      AND (
          public.service_is_public_active(s.id)
          OR (auth.uid() IS NOT NULL AND s.owner_user_id=auth.uid() AND s.deleted_at IS NULL)
      );
$$;

REVOKE ALL ON FUNCTION public.service_get_location(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.service_get_location(uuid) TO anon, authenticated;

-- Unique view: one row per (service, authenticated user). The provider's own
-- visits are never inserted, but the provider can read the aggregate.
CREATE TABLE IF NOT EXISTS public.service_listing_views (
    service_id uuid NOT NULL REFERENCES public.service_listings(id) ON DELETE CASCADE,
    viewer_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    viewed_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (service_id, viewer_user_id)
);

CREATE INDEX IF NOT EXISTS service_listing_views_service_idx
    ON public.service_listing_views(service_id);

ALTER TABLE public.service_listing_views ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.service_listing_views FROM PUBLIC, anon, authenticated;

CREATE OR REPLACE FUNCTION public.service_register_view(p_service_id uuid)
RETURNS bigint
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
DECLARE
    v_owner uuid;
    v_total bigint;
BEGIN
    SELECT s.owner_user_id
      INTO v_owner
    FROM public.service_listings s
    WHERE s.id=p_service_id
      AND s.deleted_at IS NULL
      AND (
          public.service_is_public_active(s.id)
          OR (auth.uid() IS NOT NULL AND s.owner_user_id=auth.uid())
      );

    IF v_owner IS NULL THEN
        RAISE EXCEPTION 'Service is not available';
    END IF;

    IF auth.uid() IS NOT NULL AND auth.uid() <> v_owner THEN
        INSERT INTO public.service_listing_views(service_id, viewer_user_id)
        VALUES (p_service_id, auth.uid())
        ON CONFLICT (service_id, viewer_user_id) DO NOTHING;
    END IF;

    SELECT count(*) INTO v_total
    FROM public.service_listing_views
    WHERE service_id=p_service_id;

    RETURN v_total;
END;
$$;

REVOKE ALL ON FUNCTION public.service_register_view(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.service_register_view(uuid) TO anon, authenticated;

-- Preserve evidence that the requester actually sent an enquiry message.
-- This survives chat message expiry/cleanup, unlike checking the live message row.
ALTER TABLE public.service_chat_threads
    ADD COLUMN IF NOT EXISTS enquiry_sent_at timestamptz;

UPDATE public.service_chat_threads t
SET enquiry_sent_at = (
    SELECT min(m.created_at)
    FROM public.chat_messages m
    WHERE m.conversation_id=t.conversation_id
      AND m.sender_id=t.requester_user_id
      AND char_length(btrim(coalesce(m.body,''))) > 0
)
WHERE t.enquiry_sent_at IS NULL
  AND EXISTS (
      SELECT 1
      FROM public.chat_messages m
      WHERE m.conversation_id=t.conversation_id
        AND m.sender_id=t.requester_user_id
        AND char_length(btrim(coalesce(m.body,''))) > 0
  );

CREATE OR REPLACE FUNCTION public.service_mark_enquiry_message_sent()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
BEGIN
    UPDATE public.service_chat_threads
    SET enquiry_sent_at=coalesce(enquiry_sent_at, NEW.created_at, now())
    WHERE conversation_id=NEW.conversation_id
      AND requester_user_id=NEW.sender_id;
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION public.service_mark_enquiry_message_sent() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_service_mark_enquiry_message_sent ON public.chat_messages;
CREATE TRIGGER trg_service_mark_enquiry_message_sent
AFTER INSERT ON public.chat_messages
FOR EACH ROW
EXECUTE FUNCTION public.service_mark_enquiry_message_sent();

-- Reviews are visible only while the listing is public. Reviewer email and
-- auth UUID are intentionally not exposed in the public view.
CREATE TABLE IF NOT EXISTS public.service_reviews (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    service_id uuid NOT NULL REFERENCES public.service_listings(id) ON DELETE CASCADE,
    reviewer_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    rating integer NOT NULL CHECK (rating BETWEEN 1 AND 5),
    review_text text NOT NULL CHECK (char_length(btrim(review_text)) BETWEEN 3 AND 1000),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(service_id, reviewer_user_id)
);

CREATE INDEX IF NOT EXISTS service_reviews_service_created_idx
    ON public.service_reviews(service_id, created_at DESC);

ALTER TABLE public.service_reviews ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.service_reviews FROM PUBLIC, anon, authenticated;

CREATE OR REPLACE VIEW public.service_public_reviews
WITH (security_barrier=true) AS
SELECT
    r.id,
    r.service_id,
    coalesce(
        nullif(btrim(u.raw_user_meta_data->>'full_name'), ''),
        nullif(btrim(u.raw_user_meta_data->>'name'), ''),
        'Ledger user'
    ) AS reviewer_name,
    r.rating,
    r.review_text,
    r.created_at,
    r.updated_at
FROM public.service_reviews r
JOIN auth.users u ON u.id=r.reviewer_user_id
WHERE public.service_is_public_active(r.service_id);

CREATE OR REPLACE VIEW public.service_public_review_summary
WITH (security_barrier=true) AS
SELECT
    r.service_id,
    round(avg(r.rating)::numeric, 1) AS average_rating,
    count(*)::bigint AS review_count
FROM public.service_reviews r
WHERE public.service_is_public_active(r.service_id)
GROUP BY r.service_id;

GRANT SELECT ON public.service_public_reviews, public.service_public_review_summary
TO anon, authenticated;

-- Review eligibility requires an actual message sent by the requester in
-- the service's Ledger Chat conversation, not merely opening the chat thread.
CREATE OR REPLACE FUNCTION public.service_get_review_context(p_service_id uuid)
RETURNS jsonb
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path=pg_catalog,auth,public
AS $$
DECLARE
    v_me uuid := auth.uid();
    v_owner uuid;
    v_rating integer;
    v_review text;
    v_existing boolean := false;
    v_sent_enquiry boolean := false;
    v_active boolean := false;
BEGIN
    SELECT s.owner_user_id, public.service_is_public_active(s.id)
      INTO v_owner, v_active
    FROM public.service_listings s
    WHERE s.id=p_service_id;

    IF v_owner IS NULL OR v_me IS NULL THEN
        RETURN jsonb_build_object('can_review', false, 'my_rating', NULL, 'my_review', NULL);
    END IF;

    SELECT r.rating, r.review_text
      INTO v_rating, v_review
    FROM public.service_reviews r
    WHERE r.service_id=p_service_id AND r.reviewer_user_id=v_me;

    v_existing := FOUND;

    IF v_me <> v_owner AND v_active THEN
        SELECT EXISTS (
            SELECT 1
            FROM public.service_chat_threads t
            WHERE t.service_id=p_service_id
              AND t.requester_user_id=v_me
              AND t.enquiry_sent_at IS NOT NULL
        ) INTO v_sent_enquiry;
    END IF;

    RETURN jsonb_build_object(
        'can_review', (v_me <> v_owner AND v_active AND (v_existing OR v_sent_enquiry)),
        'my_rating', v_rating,
        'my_review', v_review
    );
END;
$$;

CREATE OR REPLACE FUNCTION public.service_submit_review(
    p_service_id uuid,
    p_rating integer,
    p_review text
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path=pg_catalog,auth,public
AS $$
DECLARE
    v_me uuid := auth.uid();
    v_owner uuid;
    v_existing boolean := false;
    v_sent_enquiry boolean := false;
BEGIN
    IF v_me IS NULL THEN
        RAISE EXCEPTION 'Sign in to submit a review';
    END IF;
    IF p_rating IS NULL OR p_rating NOT BETWEEN 1 AND 5 THEN
        RAISE EXCEPTION 'Rating must be between 1 and 5';
    END IF;
    IF p_review IS NULL OR char_length(btrim(p_review)) NOT BETWEEN 3 AND 1000 THEN
        RAISE EXCEPTION 'Review must be 3-1000 characters';
    END IF;

    SELECT s.owner_user_id INTO v_owner
    FROM public.service_listings s
    WHERE s.id=p_service_id
      AND public.service_is_public_active(s.id);

    IF v_owner IS NULL THEN
        RAISE EXCEPTION 'Service is not available for review';
    END IF;
    IF v_owner=v_me THEN
        RAISE EXCEPTION 'You cannot review your own service';
    END IF;

    SELECT EXISTS (
        SELECT 1 FROM public.service_reviews r
        WHERE r.service_id=p_service_id AND r.reviewer_user_id=v_me
    ) INTO v_existing;

    IF NOT v_existing THEN
        SELECT EXISTS (
            SELECT 1
            FROM public.service_chat_threads t
            WHERE t.service_id=p_service_id
              AND t.requester_user_id=v_me
              AND t.enquiry_sent_at IS NOT NULL
        ) INTO v_sent_enquiry;

        IF NOT v_sent_enquiry THEN
            RAISE EXCEPTION 'Send an enquiry message through Ledger Chat before reviewing this service';
        END IF;
    END IF;

    INSERT INTO public.service_reviews(service_id,reviewer_user_id,rating,review_text)
    VALUES(p_service_id,v_me,p_rating,btrim(p_review))
    ON CONFLICT(service_id,reviewer_user_id)
    DO UPDATE SET
        rating=EXCLUDED.rating,
        review_text=EXCLUDED.review_text,
        updated_at=now();

    RETURN true;
END;
$$;

REVOKE ALL ON FUNCTION public.service_get_review_context(uuid) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.service_submit_review(uuid,integer,text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.service_get_review_context(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.service_submit_review(uuid,integer,text) TO authenticated;

COMMIT;

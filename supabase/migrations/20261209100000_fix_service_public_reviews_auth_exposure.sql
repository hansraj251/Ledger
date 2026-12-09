-- Fix Supabase Advisor auth_users_exposed alert.
-- The public reviews view must not reference auth.users directly.
-- Reviewer display names are snapshotted into service_reviews instead.

BEGIN;

-- 1. Keep the public display name with the review row.
ALTER TABLE public.service_reviews
    ADD COLUMN IF NOT EXISTS reviewer_name text NOT NULL DEFAULT 'Ledger user';

-- 2. Backfill existing reviews. This is the only bulk read of auth.users;
--    it runs under the migration role and is not exposed through PostgREST.
UPDATE public.service_reviews AS r
SET reviewer_name = COALESCE(
    NULLIF(BTRIM(u.raw_user_meta_data ->> 'full_name'), ''),
    NULLIF(BTRIM(u.raw_user_meta_data ->> 'name'), ''),
    'Ledger user'
)
FROM auth.users AS u
WHERE u.id = r.reviewer_user_id
  AND r.reviewer_name = 'Ledger user';

-- 3. Public view now reads only from the public reviews table.
CREATE OR REPLACE VIEW public.service_public_reviews
WITH (security_barrier = true) AS
SELECT
    r.id,
    r.service_id,
    r.reviewer_name,
    r.rating,
    r.review_text,
    r.created_at,
    r.updated_at
FROM public.service_reviews AS r
WHERE public.service_is_public_active(r.service_id);

GRANT SELECT ON public.service_public_reviews TO anon, authenticated;

-- 4. Preserve the existing RPC contract and review eligibility rules.
--    Resolve the display name inside this SECURITY DEFINER function, then
--    store it in service_reviews. The public view never joins auth.users.
CREATE OR REPLACE FUNCTION public.service_submit_review(
    p_service_id uuid,
    p_rating integer,
    p_review text
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, auth, public
AS $$
DECLARE
    v_me uuid := auth.uid();
    v_owner uuid;
    v_existing boolean := false;
    v_sent_enquiry boolean := false;
    v_reviewer_name text := 'Ledger user';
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

    SELECT s.owner_user_id
      INTO v_owner
    FROM public.service_listings AS s
    WHERE s.id = p_service_id
      AND public.service_is_public_active(s.id);

    IF v_owner IS NULL THEN
        RAISE EXCEPTION 'Service is not available for review';
    END IF;

    IF v_owner = v_me THEN
        RAISE EXCEPTION 'You cannot review your own service';
    END IF;

    SELECT EXISTS (
        SELECT 1
        FROM public.service_reviews AS r
        WHERE r.service_id = p_service_id
          AND r.reviewer_user_id = v_me
    ) INTO v_existing;

    IF NOT v_existing THEN
        SELECT EXISTS (
            SELECT 1
            FROM public.service_chat_threads AS t
            WHERE t.service_id = p_service_id
              AND t.requester_user_id = v_me
              AND t.enquiry_sent_at IS NOT NULL
        ) INTO v_sent_enquiry;

        IF NOT v_sent_enquiry THEN
            RAISE EXCEPTION
              'Send an enquiry message through Ledger Chat before reviewing this service';
        END IF;
    END IF;

    SELECT COALESCE(
        NULLIF(BTRIM(u.raw_user_meta_data ->> 'full_name'), ''),
        NULLIF(BTRIM(u.raw_user_meta_data ->> 'name'), ''),
        'Ledger user'
    )
      INTO v_reviewer_name
    FROM auth.users AS u
    WHERE u.id = v_me;

    v_reviewer_name := COALESCE(v_reviewer_name, 'Ledger user');

    INSERT INTO public.service_reviews (
        service_id,
        reviewer_user_id,
        reviewer_name,
        rating,
        review_text
    )
    VALUES (
        p_service_id,
        v_me,
        v_reviewer_name,
        p_rating,
        btrim(p_review)
    )
    ON CONFLICT (service_id, reviewer_user_id)
    DO UPDATE SET
        reviewer_name = EXCLUDED.reviewer_name,
        rating = EXCLUDED.rating,
        review_text = EXCLUDED.review_text,
        updated_at = now();

    RETURN true;
END;
$$;

REVOKE ALL ON FUNCTION
    public.service_submit_review(uuid, integer, text)
FROM PUBLIC, anon;

GRANT EXECUTE ON FUNCTION
    public.service_submit_review(uuid, integer, text)
TO authenticated;

COMMIT;

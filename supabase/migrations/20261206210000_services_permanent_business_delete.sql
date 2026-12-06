BEGIN;

-- Storage cleanup queue.
-- Listing IDs are retained independently of the deleted database rows.
CREATE TABLE IF NOT EXISTS public.service_image_cleanup_queue (
    listing_id uuid PRIMARY KEY,
    business_id uuid NOT NULL,
    attempts integer NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    locked_at timestamptz,
    last_error text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.service_image_cleanup_queue ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON public.service_image_cleanup_queue
FROM PUBLIC, anon, authenticated;

GRANT ALL ON public.service_image_cleanup_queue TO service_role;


-- Remove the old soft-delete RPC.
DROP FUNCTION IF EXISTS public.service_owner_delete_business(uuid);


-- Only the trusted service-role Edge Function may execute this RPC.
CREATE OR REPLACE FUNCTION public.service_permanently_delete_business(
    p_business_id uuid,
    p_owner_user_id uuid
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public
AS $$
DECLARE
    v_owner uuid;
    v_listing_ids uuid[];
BEGIN
    IF auth.role() IS DISTINCT FROM 'service_role' THEN
        RAISE EXCEPTION 'Service role required';
    END IF;

    IF p_business_id IS NULL OR p_owner_user_id IS NULL THEN
        RAISE EXCEPTION 'Business and owner IDs are required';
    END IF;

    SELECT b.owner_user_id
    INTO v_owner
    FROM public.service_businesses b
    WHERE b.id = p_business_id
    FOR UPDATE;

    IF v_owner IS NULL OR v_owner <> p_owner_user_id THEN
        RAISE EXCEPTION 'Business not found or not owned by this user';
    END IF;

    SELECT COALESCE(array_agg(s.id), ARRAY[]::uuid[])
    INTO v_listing_ids
    FROM public.service_listings s
    WHERE s.business_id = p_business_id;

    -- Queue every listing folder before deleting database records.
    INSERT INTO public.service_image_cleanup_queue (
        listing_id,
        business_id
    )
    SELECT u.listing_id, p_business_id
    FROM unnest(v_listing_ids) AS u(listing_id)
    ON CONFLICT (listing_id) DO NOTHING;

    -- FK cascades remove listings and their dependent database records.
    -- Canonical Ledger Chat conversations are not deleted by this operation.
    DELETE FROM public.service_businesses
    WHERE id = p_business_id
      AND owner_user_id = p_owner_user_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Business deletion failed';
    END IF;

    RETURN jsonb_build_object(
        'success', true,
        'business_id', p_business_id,
        'deleted_listing_ids', to_jsonb(v_listing_ids),
        'deleted_listing_count', cardinality(v_listing_ids)
    );
END;
$$;

REVOKE ALL ON FUNCTION public.service_permanently_delete_business(uuid, uuid)
FROM PUBLIC, anon, authenticated;

GRANT EXECUTE ON FUNCTION public.service_permanently_delete_business(uuid, uuid)
TO service_role;


-- Atomically claim cleanup jobs. SKIP LOCKED prevents workers
-- from claiming the same job concurrently.
CREATE OR REPLACE FUNCTION public.service_claim_image_cleanup(
    p_limit integer DEFAULT 20
)
RETURNS TABLE(listing_id uuid, attempts integer)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public
AS $$
BEGIN
    IF auth.role() IS DISTINCT FROM 'service_role' THEN
        RAISE EXCEPTION 'Service role required';
    END IF;

    RETURN QUERY
    WITH picked AS (
        SELECT q.listing_id
        FROM public.service_image_cleanup_queue q
        WHERE q.next_attempt_at <= now()
          AND (
              q.locked_at IS NULL
              OR q.locked_at < now() - interval '10 minutes'
          )
        ORDER BY q.created_at
        FOR UPDATE SKIP LOCKED
        LIMIT GREATEST(1, LEAST(COALESCE(p_limit, 20), 100))
    )
    UPDATE public.service_image_cleanup_queue q
    SET locked_at = now(),
        attempts = q.attempts + 1,
        updated_at = now()
    FROM picked
    WHERE q.listing_id = picked.listing_id
    RETURNING q.listing_id, q.attempts;
END;
$$;


-- Remove a job only after all Storage objects for its folder are deleted.
CREATE OR REPLACE FUNCTION public.service_complete_image_cleanup(
    p_listing_id uuid
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public
AS $$
BEGIN
    IF auth.role() IS DISTINCT FROM 'service_role' THEN
        RAISE EXCEPTION 'Service role required';
    END IF;

    DELETE FROM public.service_image_cleanup_queue
    WHERE listing_id = p_listing_id;

    RETURN FOUND;
END;
$$;


-- Release failed jobs with exponential retry delay, capped at 6 hours.
CREATE OR REPLACE FUNCTION public.service_fail_image_cleanup(
    p_listing_id uuid,
    p_error text
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public
AS $$
BEGIN
    IF auth.role() IS DISTINCT FROM 'service_role' THEN
        RAISE EXCEPTION 'Service role required';
    END IF;

    UPDATE public.service_image_cleanup_queue
    SET locked_at = NULL,
        next_attempt_at = now() + make_interval(
            secs => LEAST(21600, 30 * power(2, LEAST(attempts, 10))::integer)
        ),
        last_error = left(COALESCE(p_error, 'Unknown cleanup error'), 2000),
        updated_at = now()
    WHERE listing_id = p_listing_id;

    RETURN FOUND;
END;
$$;


REVOKE ALL ON FUNCTION public.service_claim_image_cleanup(integer)
FROM PUBLIC, anon, authenticated;

REVOKE ALL ON FUNCTION public.service_complete_image_cleanup(uuid)
FROM PUBLIC, anon, authenticated;

REVOKE ALL ON FUNCTION public.service_fail_image_cleanup(uuid, text)
FROM PUBLIC, anon, authenticated;

GRANT EXECUTE ON FUNCTION public.service_claim_image_cleanup(integer)
TO service_role;

GRANT EXECUTE ON FUNCTION public.service_complete_image_cleanup(uuid)
TO service_role;

GRANT EXECUTE ON FUNCTION public.service_fail_image_cleanup(uuid, text)
TO service_role;

COMMIT;

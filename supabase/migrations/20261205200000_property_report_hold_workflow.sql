BEGIN;

ALTER TABLE public.property_reports
    DROP CONSTRAINT IF EXISTS property_reports_status_check;

ALTER TABLE public.property_reports
    ADD CONSTRAINT property_reports_status_check
    CHECK (status IN ('open','reviewing','on_hold','resolved','dismissed'));

ALTER TABLE public.properties
    ADD COLUMN IF NOT EXISTS moderation_hold boolean NOT NULL DEFAULT false;

ALTER TABLE public.properties
    ADD COLUMN IF NOT EXISTS moderation_previous_status text;

ALTER TABLE public.properties
    DROP CONSTRAINT IF EXISTS properties_moderation_previous_status_check;

ALTER TABLE public.properties
    ADD CONSTRAINT properties_moderation_previous_status_check
    CHECK (
        moderation_previous_status IS NULL
        OR moderation_previous_status IN ('active')
    );

CREATE OR REPLACE FUNCTION public.property_admin_set_report_hold(
    p_report_id uuid,
    p_action text
)
RETURNS public.property_reports
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public
AS $$
DECLARE
    v_report public.property_reports;
    v_listing public.properties;
BEGIN
    IF auth.uid() IS NULL OR NOT public.is_property_admin() THEN
        RAISE EXCEPTION 'Property administrator permission required';
    END IF;

    IF p_action NOT IN ('hold', 'resume') THEN
        RAISE EXCEPTION 'Invalid report hold action';
    END IF;

    SELECT *
      INTO v_report
      FROM public.property_reports
     WHERE id = p_report_id
     FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Report not found';
    END IF;

    SELECT *
      INTO v_listing
      FROM public.properties
     WHERE id = v_report.property_id
     FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Listing not found';
    END IF;

    IF p_action = 'hold' THEN
        IF v_report.status = 'on_hold' THEN
            RETURN v_report;
        END IF;

        IF v_report.status NOT IN ('open', 'reviewing') THEN
            RAISE EXCEPTION 'Only open or reviewing reports can be put on hold';
        END IF;

        IF v_listing.status = 'active' AND NOT v_listing.moderation_hold THEN
            UPDATE public.properties
               SET status = 'paused',
                   moderation_hold = true,
                   moderation_previous_status = 'active',
                   updated_at = now()
             WHERE id = v_report.property_id;

        ELSIF v_listing.status = 'paused' AND v_listing.moderation_hold THEN
            -- Another report already holds this listing.
            -- Preserve the original status until every hold is resumed.

            NULL;

        ELSIF v_listing.status = 'paused' AND NOT v_listing.moderation_hold THEN
            -- Listing was already paused independently.
            -- Do not automatically reactivate it on Resume.

            NULL;

        ELSE
            RAISE EXCEPTION 'This listing is not eligible for moderation hold';
        END IF;

        UPDATE public.property_reports
           SET status = 'on_hold',
               reviewed_by = auth.uid(),
               reviewed_at = now()
         WHERE id = p_report_id
         RETURNING * INTO v_report;

    ELSE
        IF v_report.status <> 'on_hold' THEN
            RAISE EXCEPTION 'Only reports on hold can be resumed';
        END IF;

        UPDATE public.property_reports
           SET status = 'reviewing',
               reviewed_by = auth.uid(),
               reviewed_at = now()
         WHERE id = p_report_id
         RETURNING * INTO v_report;

        IF v_listing.moderation_hold
           AND NOT EXISTS (
               SELECT 1
                 FROM public.property_reports r
                WHERE r.property_id = v_report.property_id
                  AND r.status = 'on_hold'
           ) THEN

            UPDATE public.properties
               SET status = COALESCE(moderation_previous_status, 'paused'),
                   moderation_hold = false,
                   moderation_previous_status = NULL,
                   updated_at = now()
             WHERE id = v_report.property_id;
        END IF;
    END IF;

    RETURN v_report;
END;
$$;

REVOKE ALL ON FUNCTION public.property_admin_set_report_hold(uuid, text)
    FROM public, anon;

GRANT EXECUTE ON FUNCTION public.property_admin_set_report_hold(uuid, text)
    TO authenticated;

COMMIT;

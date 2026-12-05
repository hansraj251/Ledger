BEGIN;

-- Update notification generator with generic listing terminology.
CREATE OR REPLACE FUNCTION public.notify_property_lifecycle_change()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_admin record;
BEGIN
    IF NEW.status IS NOT DISTINCT FROM OLD.status THEN
        RETURN NEW;
    END IF;

    IF NEW.status = 'pending_approval' THEN
        FOR v_admin IN
            SELECT a.user_id
            FROM public.property_admins AS a
            WHERE a.is_active = true
        LOOP
            PERFORM public.enqueue_property_notification(
                v_admin.user_id,
                'approval_required',
                'Listing approval required',
                'A new listing is waiting for your review.',
                jsonb_build_object('property_id', NEW.id),
                'property:approval-required:' || NEW.id::text
            );
        END LOOP;

    ELSIF OLD.status = 'pending_approval' AND NEW.status = 'active' THEN
        PERFORM public.enqueue_property_notification(
            NEW.publisher_user_id,
            'approved',
            'Listing approved',
            'Your listing "' || NEW.title || '" is approved and now visible in Explore.',
            jsonb_build_object('property_id', NEW.id),
            'property:approved:' || NEW.id::text || ':' || COALESCE(NEW.reviewed_at::text, now()::text)
        );

    ELSIF OLD.status = 'pending_approval' AND NEW.status = 'rejected' THEN
        PERFORM public.enqueue_property_notification(
            NEW.publisher_user_id,
            'rejected',
            'Listing needs changes',
            'Your listing "' || NEW.title || '" was rejected. Reason: ' ||
                COALESCE(NULLIF(NEW.rejection_reason, ''), 'Please review the listing and resubmit.'),
            jsonb_build_object('property_id', NEW.id, 'reason', NEW.rejection_reason),
            'property:rejected:' || NEW.id::text || ':' || COALESCE(NEW.reviewed_at::text, now()::text)
        );

    ELSIF OLD.status = 'active' AND NEW.status = 'expired' THEN
        PERFORM public.enqueue_property_notification(
            NEW.publisher_user_id,
            'expired',
            'Listing expired',
            'Your listing "' || NEW.title || '" has expired. Renew it from My Listings if it is still available.',
            jsonb_build_object('property_id', NEW.id),
            'property:expired:' || NEW.id::text || ':' || COALESCE(NEW.expires_at::text, now()::text)
        );
    END IF;

    RETURN NEW;
END;
$function$;

-- Update wording in already-created notifications.
UPDATE public.property_notifications
SET
    title = replace(title, 'Property', 'Listing'),
    body = replace(
        replace(body, 'property', 'listing'),
        'Property', 'Listing'
    )
WHERE title ILIKE '%property%'
   OR body ILIKE '%property%';

COMMIT;

BEGIN;

CREATE OR REPLACE FUNCTION public.enforce_property_moderation()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'pg_catalog', 'public'
AS $function$
BEGIN
  IF auth.role() = 'service_role' OR public.is_property_admin() THEN
    IF TG_OP = 'INSERT' THEN
      IF NEW.status = 'active' THEN
        RAISE EXCEPTION 'New property listings must be submitted for approval';
      END IF;
    END IF;

    NEW.updated_at := now();
    RETURN NEW;
  END IF;

  IF TG_OP = 'INSERT' THEN
    NEW.publisher_user_id := auth.uid();

    IF NEW.status NOT IN ('draft', 'pending_approval') THEN
      RAISE EXCEPTION 'New listings must be saved as draft or submitted for approval';
    END IF;

    NEW.reviewed_by := NULL;
    NEW.reviewed_at := NULL;
    NEW.rejection_reason := NULL;
    NEW.created_at := now();
    NEW.updated_at := now();
    RETURN NEW;
  END IF;

  IF NEW.publisher_user_id IS DISTINCT FROM OLD.publisher_user_id THEN
    RAISE EXCEPTION 'Publisher cannot be changed by the listing owner';
  END IF;

  IF NEW.status IS DISTINCT FROM OLD.status THEN
    IF NEW.status NOT IN ('paused', 'rented', 'sold', 'pending_approval') THEN
      RAISE EXCEPTION 'Only an administrator can approve or reject a property';
    END IF;
  END IF;

  IF NEW.reviewed_by IS DISTINCT FROM OLD.reviewed_by
     OR NEW.reviewed_at IS DISTINCT FROM OLD.reviewed_at
     OR NEW.rejection_reason IS DISTINCT FROM OLD.rejection_reason THEN

    IF NOT (
      NEW.status = 'pending_approval'
      AND OLD.status IN ('draft', 'rejected', 'paused', 'expired')
      AND NEW.reviewed_by IS NULL
      AND NEW.reviewed_at IS NULL
      AND NEW.rejection_reason IS NULL
    ) THEN
      RAISE EXCEPTION 'Publisher and moderation fields cannot be changed by the listing owner';
    END IF;
  END IF;

  IF NEW.status = 'pending_approval'
     AND OLD.status IN ('draft', 'rejected', 'paused', 'expired') THEN

    IF NOT EXISTS (
      SELECT 1 FROM public.property_images i
      WHERE i.property_id = NEW.id
    ) OR NOT EXISTS (
      SELECT 1 FROM public.property_images i
      WHERE i.property_id = NEW.id AND i.is_cover = true
    ) THEN
      RAISE EXCEPTION 'At least one property photo and one cover photo are required';
    END IF;
  END IF;

  IF OLD.status = 'active'
     AND NEW.status NOT IN ('paused', 'rented', 'sold')
     AND (to_jsonb(NEW) - ARRAY['updated_at','status','reviewed_by','reviewed_at','rejection_reason'])
         IS DISTINCT FROM
         (to_jsonb(OLD) - ARRAY['updated_at','status','reviewed_by','reviewed_at','rejection_reason']) THEN
    NEW.status := 'pending_approval';
    NEW.reviewed_by := NULL;
    NEW.reviewed_at := NULL;
  END IF;

  NEW.updated_at := now();
  RETURN NEW;
END;
$function$;

COMMIT;

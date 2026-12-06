-- Fix: Archiving a business/service must not trigger
-- content-change moderation and reset status to pending_approval.

CREATE OR REPLACE FUNCTION public.enforce_service_business_moderation()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
BEGIN
  IF auth.role()='service_role' OR public.is_service_admin() THEN
    NEW.updated_at:=now();
    RETURN NEW;
  END IF;

  IF TG_OP='INSERT' THEN
    NEW.owner_user_id:=auth.uid();

    IF NEW.owner_user_id IS NULL THEN
      RAISE EXCEPTION 'Authentication required';
    END IF;

    IF NEW.status NOT IN ('draft','pending_approval') THEN
      RAISE EXCEPTION 'Invalid initial business status';
    END IF;

    NEW.reviewed_by:=NULL;
    NEW.reviewed_at:=NULL;
    NEW.rejection_reason:=NULL;
    NEW.created_at:=now();
    NEW.updated_at:=now();
    RETURN NEW;
  END IF;

  IF NEW.owner_user_id IS DISTINCT FROM OLD.owner_user_id THEN
    RAISE EXCEPTION 'Business owner cannot be changed';
  END IF;

  IF (
    NEW.reviewed_by IS DISTINCT FROM OLD.reviewed_by
    OR NEW.reviewed_at IS DISTINCT FROM OLD.reviewed_at
    OR NEW.rejection_reason IS DISTINCT FROM OLD.rejection_reason
  )
  AND NOT (
    NEW.status='pending_approval'
    AND NEW.reviewed_by IS NULL
    AND NEW.reviewed_at IS NULL
    AND NEW.rejection_reason IS NULL
  ) THEN
    RAISE EXCEPTION 'Only moderator can change moderation fields';
  END IF;

  IF NEW.status IS DISTINCT FROM OLD.status
     AND NEW.status NOT IN ('paused','pending_approval') THEN
    RAISE EXCEPTION 'Only moderator can approve or reject a business';
  END IF;

  IF OLD.status='approved' AND
    (
      to_jsonb(NEW)-ARRAY[
        'updated_at','status','reviewed_by',
        'reviewed_at','rejection_reason','deleted_at'
      ]
    ) IS DISTINCT FROM
    (
      to_jsonb(OLD)-ARRAY[
        'updated_at','status','reviewed_by',
        'reviewed_at','rejection_reason','deleted_at'
      ]
    )
  THEN
    NEW.status:='pending_approval';
    NEW.reviewed_by:=NULL;
    NEW.reviewed_at:=NULL;
    NEW.rejection_reason:=NULL;
  END IF;

  NEW.updated_at:=now();
  RETURN NEW;
END;
$$;


CREATE OR REPLACE FUNCTION public.enforce_service_listing_moderation()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path=pg_catalog,public
AS $$
DECLARE
  v_owner uuid;
BEGIN
  IF auth.role()='service_role' OR public.is_service_admin() THEN
    NEW.updated_at:=now();
    RETURN NEW;
  END IF;

  SELECT owner_user_id
  INTO v_owner
  FROM public.service_businesses
  WHERE id=NEW.business_id;

  IF v_owner IS NULL THEN
    RAISE EXCEPTION 'Business not found';
  END IF;

  IF TG_OP='INSERT' THEN
    IF v_owner<>auth.uid() THEN
      RAISE EXCEPTION 'You do not own this business';
    END IF;

    NEW.owner_user_id:=v_owner;

    IF NEW.status NOT IN ('draft','pending_approval') THEN
      RAISE EXCEPTION 'Invalid initial service status';
    END IF;

    NEW.reviewed_by:=NULL;
    NEW.reviewed_at:=NULL;
    NEW.rejection_reason:=NULL;
    NEW.created_at:=now();
    NEW.updated_at:=now();
    RETURN NEW;
  END IF;

  IF NEW.owner_user_id IS DISTINCT FROM OLD.owner_user_id
     OR NEW.business_id IS DISTINCT FROM OLD.business_id THEN
    RAISE EXCEPTION 'Service owner and business cannot be changed';
  END IF;

  IF v_owner<>OLD.owner_user_id THEN
    RAISE EXCEPTION 'Business ownership mismatch';
  END IF;

  IF (
    NEW.reviewed_by IS DISTINCT FROM OLD.reviewed_by
    OR NEW.reviewed_at IS DISTINCT FROM OLD.reviewed_at
    OR NEW.rejection_reason IS DISTINCT FROM OLD.rejection_reason
  )
  AND NOT (
    NEW.status='pending_approval'
    AND NEW.reviewed_by IS NULL
    AND NEW.reviewed_at IS NULL
    AND NEW.rejection_reason IS NULL
  ) THEN
    RAISE EXCEPTION 'Only moderator can change moderation fields';
  END IF;

  IF NEW.status IS DISTINCT FROM OLD.status
     AND NEW.status NOT IN ('paused','pending_approval') THEN
    RAISE EXCEPTION 'Only moderator can approve or reject a service';
  END IF;

  IF OLD.status='active' AND
    (
      to_jsonb(NEW)-ARRAY[
        'updated_at','status','reviewed_by',
        'reviewed_at','rejection_reason','deleted_at'
      ]
    ) IS DISTINCT FROM
    (
      to_jsonb(OLD)-ARRAY[
        'updated_at','status','reviewed_by',
        'reviewed_at','rejection_reason','deleted_at'
      ]
    )
  THEN
    NEW.status:='pending_approval';
    NEW.reviewed_by:=NULL;
    NEW.reviewed_at:=NULL;
    NEW.rejection_reason:=NULL;
  END IF;

  NEW.updated_at:=now();
  RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION public.enforce_service_business_moderation()
FROM PUBLIC,anon,authenticated;

REVOKE ALL ON FUNCTION public.enforce_service_listing_moderation()
FROM PUBLIC,anon,authenticated;

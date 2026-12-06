-- Align Services Marketplace: Phase 1 foundation
-- Multiple businesses per owner; independent service listings; enquiry via Ledger Chat.
-- No booking or payment functionality is introduced in this migration.
BEGIN;

CREATE TABLE IF NOT EXISTS public.service_admins (
  user_id uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
  is_active boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now(),
  created_by uuid REFERENCES auth.users(id) ON DELETE SET NULL
);

CREATE TABLE IF NOT EXISTS public.service_categories (
  slug text PRIMARY KEY CHECK (slug ~ '^[a-z0-9_]{2,50}$'),
  name text NOT NULL CHECK (length(btrim(name)) BETWEEN 2 AND 80),
  description text,
  sort_order integer NOT NULL DEFAULT 0,
  is_active boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
INSERT INTO public.service_categories(slug,name,description,sort_order) VALUES
 ('food_catering','Food & Catering','Restaurants, tiffin, catering and food services',10),
 ('rooms_stay','Rooms & Stay','Rooms, homestays and accommodation',20),
 ('home_services','Home Services','Repair, cleaning, plumbing and electrical services',30),
 ('beauty_wellness','Beauty & Wellness','Salon, grooming, fitness and wellness',40),
 ('travel_transport','Travel & Transport','Taxi, rental and transport services',50),
 ('events_functions','Events & Functions','Venues, decoration and event services',60),
 ('education','Education','Tuition, coaching and training',70),
 ('professional_services','Professional Services','Consulting and professional services',80),
 ('other','Other Services','Other service categories',90)
ON CONFLICT(slug) DO UPDATE SET name=excluded.name,description=excluded.description,
 sort_order=excluded.sort_order,updated_at=now();

-- A user may own multiple businesses.
CREATE TABLE IF NOT EXISTS public.service_businesses (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  owner_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  business_name text NOT NULL CHECK(length(btrim(business_name)) BETWEEN 2 AND 120),
  business_description text NOT NULL CHECK(length(btrim(business_description)) BETWEEN 20 AND 3000),
  business_type text CHECK(business_type IS NULL OR length(btrim(business_type))<=80),
  website_url text CHECK(website_url IS NULL OR website_url ~* '^https?://[^[:space:]]+$'),
  country text NOT NULL DEFAULT 'India' CHECK(country='India'),
  state text NOT NULL CHECK(length(btrim(state)) BETWEEN 2 AND 80),
  city text NOT NULL CHECK(length(btrim(city)) BETWEEN 2 AND 100),
  locality text CHECK(locality IS NULL OR length(btrim(locality))<=120),
  pincode text CHECK(pincode IS NULL OR pincode ~ '^[0-9]{6}$'),
  latitude double precision CHECK(latitude IS NULL OR latitude BETWEEN -90 AND 90),
  longitude double precision CHECK(longitude IS NULL OR longitude BETWEEN -180 AND 180),
  CONSTRAINT service_businesses_coordinates_pair_check
    CHECK((latitude IS NULL)=(longitude IS NULL)),
  status text NOT NULL DEFAULT 'draft'
    CHECK(status IN ('draft','pending_approval','approved','rejected','paused')),
  rejection_reason text,
  reviewed_by uuid REFERENCES auth.users(id) ON DELETE SET NULL,
  reviewed_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS service_businesses_owner_idx
 ON public.service_businesses(owner_user_id,created_at DESC);
CREATE INDEX IF NOT EXISTS service_businesses_location_idx
 ON public.service_businesses(status,state,city);

-- Every service is an independent listing under one business profile.
CREATE TABLE IF NOT EXISTS public.service_listings (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  business_id uuid NOT NULL REFERENCES public.service_businesses(id) ON DELETE CASCADE,
  owner_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  category_slug text NOT NULL REFERENCES public.service_categories(slug),
  service_name text NOT NULL CHECK(length(btrim(service_name)) BETWEEN 3 AND 120),
  description text NOT NULL CHECK(length(btrim(description)) BETWEEN 20 AND 5000),
  pricing_type text NOT NULL DEFAULT 'quote'
    CHECK(pricing_type IN ('fixed','starting_from','per_unit','quote')),
  price numeric(14,2),
  price_unit text CHECK(price_unit IS NULL OR length(btrim(price_unit)) BETWEEN 1 AND 40),
  currency_code text NOT NULL DEFAULT 'INR' CHECK(currency_code='INR'),
  service_mode text NOT NULL DEFAULT 'at_customer'
    CHECK(service_mode IN ('at_business','at_customer','online','both')),
  country text NOT NULL DEFAULT 'India' CHECK(country='India'),
  state text NOT NULL CHECK(length(btrim(state)) BETWEEN 2 AND 80),
  city text NOT NULL CHECK(length(btrim(city)) BETWEEN 2 AND 100),
  locality text CHECK(locality IS NULL OR length(btrim(locality))<=120),
  -- Exact provider coordinates are used for proximity matching, not exposed
  -- by public listing views. The app may prefill these from the business profile.
  latitude double precision CHECK(latitude IS NULL OR latitude BETWEEN -90 AND 90),
  longitude double precision CHECK(longitude IS NULL OR longitude BETWEEN -180 AND 180),
  service_radius_km numeric(7,2) CHECK(service_radius_km IS NULL OR service_radius_km BETWEEN 0 AND 1000),
  category_details jsonb NOT NULL DEFAULT '{}'::jsonb
    CHECK(jsonb_typeof(category_details)='object' AND octet_length(category_details::text)<=12000),
  status text NOT NULL DEFAULT 'draft'
    CHECK(status IN ('draft','pending_approval','active','rejected','paused','expired')),
  rejection_reason text,
  reviewed_by uuid REFERENCES auth.users(id) ON DELETE SET NULL,
  reviewed_at timestamptz,
  expires_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CHECK((pricing_type='quote' AND price IS NULL) OR
        (pricing_type<>'quote' AND price IS NOT NULL AND price>=0)),
  CHECK(pricing_type<>'per_unit' OR price_unit IS NOT NULL),
  CHECK((latitude IS NULL)=(longitude IS NULL)),
  CHECK(service_mode='online' OR latitude IS NOT NULL),
  CHECK(service_mode NOT IN ('at_customer','both') OR (service_radius_km IS NOT NULL AND service_radius_km>0))
);
CREATE INDEX IF NOT EXISTS service_listings_search_idx
 ON public.service_listings(status,category_slug,state,city,created_at DESC);
CREATE INDEX IF NOT EXISTS service_listings_owner_idx
 ON public.service_listings(owner_user_id,created_at DESC);
CREATE INDEX IF NOT EXISTS service_listings_business_idx
 ON public.service_listings(business_id,created_at DESC);
CREATE INDEX IF NOT EXISTS service_listings_price_idx
 ON public.service_listings(category_slug,price) WHERE status='active' AND price IS NOT NULL;
CREATE INDEX IF NOT EXISTS service_listings_location_idx
 ON public.service_listings(latitude,longitude)
 WHERE status='active' AND latitude IS NOT NULL AND longitude IS NOT NULL;
COMMENT ON COLUMN public.service_listings.latitude IS
 'Private service location latitude used by nearby search; not exposed in public listing views.';
COMMENT ON COLUMN public.service_listings.longitude IS
 'Private service location longitude used by nearby search; not exposed in public listing views.';

-- If the service form omits coordinates, inherit the business profile pin.
-- A non-online service still requires a valid pin after this trigger runs.
CREATE OR REPLACE FUNCTION public.set_service_listing_location()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public AS $$
DECLARE
 v_business_lat double precision;
 v_business_lng double precision;
BEGIN
 -- Inherit the complete business pin only when both service coordinates
 -- are omitted. Never combine one service coordinate with one business
 -- coordinate; the table CHECK constraint rejects a partially supplied pin.
 IF NEW.service_mode<>'online'
    AND NEW.latitude IS NULL AND NEW.longitude IS NULL THEN
   SELECT b.latitude,b.longitude INTO v_business_lat,v_business_lng
   FROM public.service_businesses b WHERE b.id=NEW.business_id;
   NEW.latitude:=v_business_lat;
   NEW.longitude:=v_business_lng;
 END IF;
 RETURN NEW;
END; $$;
REVOKE ALL ON FUNCTION public.set_service_listing_location() FROM PUBLIC;
DROP TRIGGER IF EXISTS service_listings_set_location ON public.service_listings;
CREATE TRIGGER service_listings_set_location
 BEFORE INSERT OR UPDATE OF business_id,service_mode,latitude,longitude
 ON public.service_listings
 FOR EACH ROW EXECUTE FUNCTION public.set_service_listing_location();

CREATE TABLE IF NOT EXISTS public.service_images (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  service_id uuid NOT NULL REFERENCES public.service_listings(id) ON DELETE CASCADE,
  storage_path text NOT NULL UNIQUE,
  display_order integer NOT NULL DEFAULT 0 CHECK(display_order>=0),
  is_cover boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS service_images_order_idx ON public.service_images(service_id,display_order);
CREATE UNIQUE INDEX IF NOT EXISTS service_images_one_cover_idx
 ON public.service_images(service_id) WHERE is_cover=true;

CREATE TABLE IF NOT EXISTS public.service_favorites (
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  service_id uuid NOT NULL REFERENCES public.service_listings(id) ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY(user_id,service_id)
);
CREATE TABLE IF NOT EXISTS public.service_reports (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  service_id uuid NOT NULL REFERENCES public.service_listings(id) ON DELETE CASCADE,
  reporter_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  reason text NOT NULL CHECK(reason IN ('fake_service','wrong_photos','incorrect_details','spam','duplicate','other')),
  details text CHECK(details IS NULL OR length(details)<=2000),
  status text NOT NULL DEFAULT 'open' CHECK(status IN ('open','reviewing','resolved','dismissed')),
  reviewed_by uuid REFERENCES auth.users(id) ON DELETE SET NULL,
  reviewed_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(), UNIQUE(service_id,reporter_user_id)
);
CREATE INDEX IF NOT EXISTS service_reports_status_idx ON public.service_reports(status,created_at DESC);

-- One enquiry association per customer/service. Multiple service enquiries
-- between the same two users reuse Ledger Chat's canonical direct conversation.
CREATE TABLE IF NOT EXISTS public.service_chat_threads (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  service_id uuid NOT NULL REFERENCES public.service_listings(id) ON DELETE CASCADE,
  business_id uuid NOT NULL REFERENCES public.service_businesses(id) ON DELETE CASCADE,
  conversation_id uuid NOT NULL REFERENCES public.chat_conversations(id) ON DELETE CASCADE,
  requester_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  owner_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE(service_id,requester_user_id), CHECK(requester_user_id<>owner_user_id)
);
CREATE INDEX IF NOT EXISTS service_chat_threads_requester_idx
 ON public.service_chat_threads(requester_user_id,created_at DESC);
CREATE INDEX IF NOT EXISTS service_chat_threads_owner_idx
 ON public.service_chat_threads(owner_user_id,created_at DESC);
CREATE INDEX IF NOT EXISTS service_chat_threads_conversation_idx
 ON public.service_chat_threads(conversation_id,created_at DESC);

-- SECURITY DEFINER helpers: fixed search_path and explicit execution grants.
CREATE OR REPLACE FUNCTION public.is_service_admin()
RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog,public AS $$
 SELECT auth.uid() IS NOT NULL AND EXISTS(SELECT 1 FROM public.service_admins a
 WHERE a.user_id=auth.uid() AND a.is_active=true);
$$;
CREATE OR REPLACE FUNCTION public.service_business_is_owned(p_id uuid)
RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog,public AS $$
 SELECT auth.uid() IS NOT NULL AND EXISTS(SELECT 1 FROM public.service_businesses b
 WHERE b.id=p_id AND b.owner_user_id=auth.uid());
$$;
CREATE OR REPLACE FUNCTION public.service_is_public_active(p_id uuid)
RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog,public AS $$
 SELECT EXISTS(SELECT 1 FROM public.service_listings s
 JOIN public.service_businesses b ON b.id=s.business_id
 JOIN public.service_categories c ON c.slug=s.category_slug
 WHERE s.id=p_id AND s.status='active' AND b.status='approved' AND c.is_active=true
 AND (s.expires_at IS NULL OR s.expires_at>now()));
$$;
-- A Storage object is publicly readable only after it is linked to a
-- service_images row. This prevents an uploaded-but-unlinked object from
-- becoming public while its active listing is still awaiting the metadata
-- insert that triggers re-approval.
CREATE OR REPLACE FUNCTION public.service_is_public_image(p_service_id uuid,p_storage_path text)
RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog,public AS $$
 SELECT public.service_is_public_active(p_service_id)
   AND EXISTS (
     SELECT 1 FROM public.service_images i
     WHERE i.service_id=p_service_id AND i.storage_path=p_storage_path
   );
$$;

CREATE OR REPLACE FUNCTION public.service_can_read(p_id uuid)
RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog,public AS $$
 SELECT EXISTS(SELECT 1 FROM public.service_listings s WHERE s.id=p_id AND s.owner_user_id=auth.uid())
 OR public.service_is_public_active(p_id) OR public.is_service_admin();
$$;
CREATE OR REPLACE FUNCTION public.service_owner_can_edit_images(p_id uuid)
RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog,public AS $$
 SELECT auth.uid() IS NOT NULL AND EXISTS(SELECT 1 FROM public.service_listings s
 WHERE s.id=p_id AND s.owner_user_id=auth.uid()
 AND s.status IN ('draft','pending_approval','rejected','paused','expired'));
$$;

-- Owners may change image metadata while a listing is active. The AFTER trigger
-- immediately moves an active listing to pending_approval, hiding it publicly
-- until a moderator reviews the changed images. Direct Storage overwrite/delete
-- remains blocked while active to prevent bypassing this moderation transition.
CREATE OR REPLACE FUNCTION public.service_owner_can_change_images(p_id uuid)
RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog,public AS $$
 SELECT auth.uid() IS NOT NULL AND EXISTS(SELECT 1 FROM public.service_listings s
 WHERE s.id=p_id AND s.owner_user_id=auth.uid()
 AND s.status IN ('draft','pending_approval','rejected','paused','expired','active'));
$$;

REVOKE ALL ON FUNCTION public.is_service_admin() FROM PUBLIC;
REVOKE ALL ON FUNCTION public.service_business_is_owned(uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.service_is_public_active(uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.service_is_public_image(uuid,text) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.service_can_read(uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.service_owner_can_edit_images(uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.service_owner_can_change_images(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.is_service_admin() TO authenticated;
GRANT EXECUTE ON FUNCTION public.service_business_is_owned(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.service_is_public_active(uuid) TO anon,authenticated;
GRANT EXECUTE ON FUNCTION public.service_is_public_image(uuid,text) TO anon,authenticated;
GRANT EXECUTE ON FUNCTION public.service_can_read(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.service_owner_can_edit_images(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.service_owner_can_change_images(uuid) TO authenticated;

ALTER TABLE public.service_admins ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.service_categories ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.service_businesses ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.service_listings ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.service_images ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.service_favorites ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.service_reports ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.service_chat_threads ENABLE ROW LEVEL SECURITY;

CREATE POLICY service_categories_active_select ON public.service_categories
 FOR SELECT TO anon,authenticated USING(is_active=true);
CREATE POLICY service_businesses_owner_admin_select ON public.service_businesses
 FOR SELECT TO authenticated USING(owner_user_id=auth.uid() OR public.is_service_admin());
CREATE POLICY service_businesses_owner_insert ON public.service_businesses
 FOR INSERT TO authenticated WITH CHECK(owner_user_id=auth.uid());
CREATE POLICY service_businesses_owner_update ON public.service_businesses
 FOR UPDATE TO authenticated USING(owner_user_id=auth.uid()) WITH CHECK(owner_user_id=auth.uid());
-- Hard delete is intentionally not exposed yet: Storage-object cleanup must be
-- implemented before deleting a business and cascading its service media.
CREATE POLICY service_listings_owner_admin_select ON public.service_listings
 FOR SELECT TO authenticated USING(owner_user_id=auth.uid() OR public.service_is_public_active(id) OR public.is_service_admin());
CREATE POLICY service_listings_public_select ON public.service_listings
 FOR SELECT TO anon USING(public.service_is_public_active(id));
CREATE POLICY service_listings_owner_insert ON public.service_listings
 FOR INSERT TO authenticated WITH CHECK(owner_user_id=auth.uid() AND public.service_business_is_owned(business_id));
CREATE POLICY service_listings_owner_update ON public.service_listings
 FOR UPDATE TO authenticated USING(owner_user_id=auth.uid())
 WITH CHECK(owner_user_id=auth.uid() AND public.service_business_is_owned(business_id));
-- Hard delete is intentionally deferred until a trusted media-cleanup workflow exists.
CREATE POLICY service_images_select ON public.service_images
 FOR SELECT TO authenticated USING(public.service_can_read(service_id));
CREATE POLICY service_images_insert ON public.service_images
 FOR INSERT TO authenticated WITH CHECK(public.service_owner_can_change_images(service_id));
CREATE POLICY service_images_update ON public.service_images
 FOR UPDATE TO authenticated USING(public.service_owner_can_change_images(service_id))
 WITH CHECK(public.service_owner_can_change_images(service_id));
CREATE POLICY service_images_delete ON public.service_images
 FOR DELETE TO authenticated USING(public.service_owner_can_change_images(service_id));
CREATE POLICY service_favorites_self_all ON public.service_favorites
 FOR ALL TO authenticated USING(user_id=auth.uid())
 WITH CHECK(user_id=auth.uid() AND public.service_is_public_active(service_id));
CREATE POLICY service_reports_submit ON public.service_reports
 FOR INSERT TO authenticated WITH CHECK(reporter_user_id=auth.uid() AND public.service_is_public_active(service_id));
CREATE POLICY service_reports_reporter_admin_select ON public.service_reports
 FOR SELECT TO authenticated USING(reporter_user_id=auth.uid() OR public.is_service_admin());
CREATE POLICY service_reports_admin_update ON public.service_reports
 FOR UPDATE TO authenticated USING(public.is_service_admin()) WITH CHECK(public.is_service_admin());
CREATE POLICY service_chat_threads_participant_select ON public.service_chat_threads
 FOR SELECT TO authenticated USING(requester_user_id=auth.uid() OR owner_user_id=auth.uid());

-- Public views omit owner UUIDs, moderation fields, exact coordinates, PIN and raw JSON details.
CREATE OR REPLACE VIEW public.service_public_businesses WITH(security_barrier=true) AS
 SELECT b.id,b.business_name,b.business_description,b.business_type,b.website_url,
 b.country,b.state,b.city,b.locality,b.created_at
 FROM public.service_businesses b WHERE b.status='approved';
CREATE OR REPLACE VIEW public.service_public_listings WITH(security_barrier=true) AS
 SELECT s.id,s.business_id,b.business_name,s.category_slug,c.name AS category_name,
 s.service_name,s.description,s.pricing_type,s.price,s.price_unit,s.currency_code,
 s.service_mode,s.country,s.state,s.city,s.locality,s.service_radius_km,
 s.created_at,s.updated_at,s.expires_at
 FROM public.service_listings s JOIN public.service_businesses b ON b.id=s.business_id
 JOIN public.service_categories c ON c.slug=s.category_slug
 WHERE s.status='active' AND b.status='approved' AND c.is_active=true
 AND (s.expires_at IS NULL OR s.expires_at>now());
CREATE OR REPLACE VIEW public.service_public_images WITH(security_barrier=true) AS
 SELECT i.service_id,i.storage_path,i.display_order,i.is_cover FROM public.service_images i
 WHERE public.service_is_public_active(i.service_id);
CREATE OR REPLACE VIEW public.service_my_businesses WITH(security_barrier=true) AS
 SELECT b.* FROM public.service_businesses b WHERE b.owner_user_id=auth.uid();
CREATE OR REPLACE VIEW public.service_my_listings WITH(security_barrier=true) AS
 SELECT s.* FROM public.service_listings s WHERE s.owner_user_id=auth.uid();
CREATE OR REPLACE VIEW public.service_admin_businesses WITH(security_barrier=true) AS
 SELECT b.* FROM public.service_businesses b WHERE public.is_service_admin();
CREATE OR REPLACE VIEW public.service_admin_listings WITH(security_barrier=true) AS
 SELECT s.* FROM public.service_listings s WHERE public.is_service_admin();

-- Nearby search uses caller-supplied device coordinates at search time.
-- Caller coordinates are not persisted; exact provider coordinates are private.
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
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog,public AS $$
 WITH candidates AS (
   SELECT s.*,b.business_name,c.name AS category_name,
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
     AND s.status='active' AND b.status='approved' AND c.is_active=true
     AND s.service_mode<>'online'
     AND s.latitude IS NOT NULL AND s.longitude IS NOT NULL
     AND (p_category_slug IS NULL OR s.category_slug=p_category_slug)
     -- Bounding box prefilter uses the location index before exact distance.
     AND s.latitude BETWEEN p_latitude-(p_radius_km::double precision/110.574)
                        AND p_latitude+(p_radius_km::double precision/110.574)
     AND s.longitude BETWEEN
       p_longitude-(p_radius_km::double precision/(111.320*GREATEST(abs(cos(radians(p_latitude))),0.01)))
       AND p_longitude+(p_radius_km::double precision/(111.320*GREATEST(abs(cos(radians(p_latitude))),0.01)))
     AND (s.expires_at IS NULL OR s.expires_at>now())
 )
 SELECT c.id,c.business_id,c.business_name,c.category_slug,c.category_name,
   c.service_name,c.description,c.pricing_type,c.price,c.price_unit,c.currency_code,
   c.service_mode,c.country,c.state,c.city,c.locality,c.service_radius_km,
   round(c.calculated_distance_km::numeric,1),
   c.created_at,img.storage_path
 FROM candidates c
 LEFT JOIN LATERAL (
   SELECT si.storage_path FROM public.service_images si
   WHERE si.service_id=c.id
   ORDER BY si.is_cover DESC,si.display_order,si.created_at
   LIMIT 1
 ) img ON true
 WHERE c.calculated_distance_km<=p_radius_km::double precision
   -- At-customer-only providers must cover the caller's location.
   AND (c.service_mode<>'at_customer'
        OR c.service_radius_km::double precision>=c.calculated_distance_km)
 ORDER BY c.calculated_distance_km ASC,c.created_at DESC;
$$;

REVOKE ALL ON FUNCTION public.service_search_nearby(double precision,double precision,numeric,text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.service_search_nearby(double precision,double precision,numeric,text) TO anon,authenticated;
COMMENT ON FUNCTION public.service_search_nearby(double precision,double precision,numeric,text)
 IS 'Returns active public services near caller-supplied coordinates; caller coordinates are not stored.';

REVOKE ALL ON public.service_admins,public.service_categories,public.service_businesses,
 public.service_listings,public.service_images,public.service_favorites,
 public.service_reports,public.service_chat_threads FROM PUBLIC,anon,authenticated;
GRANT SELECT ON public.service_categories TO anon,authenticated;
GRANT SELECT ON public.service_public_businesses,public.service_public_listings,public.service_public_images TO anon,authenticated;
GRANT SELECT ON public.service_my_businesses,public.service_my_listings,
 public.service_admin_businesses,public.service_admin_listings TO authenticated;
GRANT INSERT,UPDATE ON public.service_businesses TO authenticated;
GRANT SELECT (id) ON public.service_businesses TO authenticated;
GRANT INSERT,UPDATE ON public.service_listings TO authenticated;
GRANT SELECT (id) ON public.service_listings TO authenticated;
GRANT SELECT,INSERT,UPDATE,DELETE ON public.service_images TO authenticated;
GRANT SELECT,INSERT,DELETE ON public.service_favorites TO authenticated;
GRANT SELECT,INSERT,UPDATE ON public.service_reports TO authenticated;
GRANT SELECT ON public.service_chat_threads TO authenticated;
GRANT SELECT,INSERT,UPDATE,DELETE ON public.service_admins TO service_role;

-- Owner cannot forge moderation state. Changes to approved content return it to review.
CREATE OR REPLACE FUNCTION public.enforce_service_business_moderation()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public AS $$
BEGIN
 IF auth.role()='service_role' OR public.is_service_admin() THEN NEW.updated_at:=now(); RETURN NEW; END IF;
 IF TG_OP='INSERT' THEN
  NEW.owner_user_id:=auth.uid();
  IF NEW.owner_user_id IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;
  IF NEW.status NOT IN ('draft','pending_approval') THEN RAISE EXCEPTION 'Invalid initial business status'; END IF;
  NEW.reviewed_by:=NULL; NEW.reviewed_at:=NULL; NEW.rejection_reason:=NULL;
  NEW.created_at:=now(); NEW.updated_at:=now(); RETURN NEW;
 END IF;
 IF NEW.owner_user_id IS DISTINCT FROM OLD.owner_user_id THEN RAISE EXCEPTION 'Business owner cannot be changed'; END IF;
 IF (NEW.reviewed_by IS DISTINCT FROM OLD.reviewed_by OR NEW.reviewed_at IS DISTINCT FROM OLD.reviewed_at
     OR NEW.rejection_reason IS DISTINCT FROM OLD.rejection_reason)
    AND NOT(NEW.status='pending_approval' AND NEW.reviewed_by IS NULL
            AND NEW.reviewed_at IS NULL AND NEW.rejection_reason IS NULL) THEN
  RAISE EXCEPTION 'Only moderator can change moderation fields';
 END IF;
 IF NEW.status IS DISTINCT FROM OLD.status AND NEW.status NOT IN ('paused','pending_approval') THEN
  RAISE EXCEPTION 'Only moderator can approve or reject a business';
 END IF;
 IF OLD.status='approved' AND
   (to_jsonb(NEW)-ARRAY['updated_at','status','reviewed_by','reviewed_at','rejection_reason']) IS DISTINCT FROM
   (to_jsonb(OLD)-ARRAY['updated_at','status','reviewed_by','reviewed_at','rejection_reason']) THEN
  NEW.status:='pending_approval'; NEW.reviewed_by:=NULL; NEW.reviewed_at:=NULL; NEW.rejection_reason:=NULL;
 END IF;
 NEW.updated_at:=now(); RETURN NEW;
END; $$;
CREATE OR REPLACE FUNCTION public.enforce_service_listing_moderation()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public AS $$
DECLARE v_owner uuid;
BEGIN
 IF auth.role()='service_role' OR public.is_service_admin() THEN NEW.updated_at:=now(); RETURN NEW; END IF;
 SELECT owner_user_id INTO v_owner FROM public.service_businesses WHERE id=NEW.business_id;
 IF v_owner IS NULL THEN RAISE EXCEPTION 'Business not found'; END IF;
 IF TG_OP='INSERT' THEN
  IF v_owner<>auth.uid() THEN RAISE EXCEPTION 'You do not own this business'; END IF;
  NEW.owner_user_id:=v_owner;
  IF NEW.status NOT IN ('draft','pending_approval') THEN RAISE EXCEPTION 'Invalid initial service status'; END IF;
  NEW.reviewed_by:=NULL; NEW.reviewed_at:=NULL; NEW.rejection_reason:=NULL;
  NEW.created_at:=now(); NEW.updated_at:=now(); RETURN NEW;
 END IF;
 IF NEW.owner_user_id IS DISTINCT FROM OLD.owner_user_id OR NEW.business_id IS DISTINCT FROM OLD.business_id THEN
  RAISE EXCEPTION 'Service owner and business cannot be changed';
 END IF;
 IF v_owner<>OLD.owner_user_id THEN RAISE EXCEPTION 'Business ownership mismatch'; END IF;
 IF (NEW.reviewed_by IS DISTINCT FROM OLD.reviewed_by OR NEW.reviewed_at IS DISTINCT FROM OLD.reviewed_at
     OR NEW.rejection_reason IS DISTINCT FROM OLD.rejection_reason)
    AND NOT(NEW.status='pending_approval' AND NEW.reviewed_by IS NULL
            AND NEW.reviewed_at IS NULL AND NEW.rejection_reason IS NULL) THEN
  RAISE EXCEPTION 'Only moderator can change moderation fields';
 END IF;
 IF NEW.status IS DISTINCT FROM OLD.status AND NEW.status NOT IN ('paused','pending_approval') THEN
  RAISE EXCEPTION 'Only moderator can approve or reject a service';
 END IF;
 IF OLD.status='active' AND
   (to_jsonb(NEW)-ARRAY['updated_at','status','reviewed_by','reviewed_at','rejection_reason']) IS DISTINCT FROM
   (to_jsonb(OLD)-ARRAY['updated_at','status','reviewed_by','reviewed_at','rejection_reason']) THEN
  NEW.status:='pending_approval'; NEW.reviewed_by:=NULL; NEW.reviewed_at:=NULL; NEW.rejection_reason:=NULL;
 END IF;
 NEW.updated_at:=now(); RETURN NEW;
END; $$;
REVOKE ALL ON FUNCTION public.enforce_service_business_moderation() FROM PUBLIC,anon,authenticated;
REVOKE ALL ON FUNCTION public.enforce_service_listing_moderation() FROM PUBLIC,anon,authenticated;
CREATE TRIGGER trg_enforce_service_business_moderation BEFORE INSERT OR UPDATE ON public.service_businesses
 FOR EACH ROW EXECUTE FUNCTION public.enforce_service_business_moderation();
CREATE TRIGGER trg_enforce_service_listing_moderation BEFORE INSERT OR UPDATE ON public.service_listings
 FOR EACH ROW EXECUTE FUNCTION public.enforce_service_listing_moderation();

-- When a business leaves approved status, pause its active services permanently
-- until the owner deliberately resubmits each service after business approval.
CREATE OR REPLACE FUNCTION public.pause_services_when_business_unapproved()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public AS $$
BEGIN
 IF OLD.status='approved' AND NEW.status<>'approved' THEN
  UPDATE public.service_listings SET status='paused',updated_at=now()
  WHERE business_id=NEW.id AND status='active';
 END IF;
 RETURN NEW;
END; $$;
REVOKE ALL ON FUNCTION public.pause_services_when_business_unapproved() FROM PUBLIC,anon,authenticated;
CREATE TRIGGER trg_pause_services_when_business_unapproved
 AFTER UPDATE OF status ON public.service_businesses
 FOR EACH ROW EXECUTE FUNCTION public.pause_services_when_business_unapproved();

CREATE OR REPLACE FUNCTION public.service_business_submit_for_review(p_id uuid)
RETURNS public.service_businesses LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public AS $$
DECLARE v public.service_businesses;
BEGIN
 IF auth.uid() IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;
 UPDATE public.service_businesses SET status='pending_approval',reviewed_by=NULL,reviewed_at=NULL,
 rejection_reason=NULL,updated_at=now() WHERE id=p_id AND owner_user_id=auth.uid()
 AND status IN('draft','rejected','paused') RETURNING * INTO v;
 IF v.id IS NULL THEN RAISE EXCEPTION 'Business not found or not eligible'; END IF; RETURN v;
END; $$;
CREATE OR REPLACE FUNCTION public.service_submit_for_review(p_id uuid)
RETURNS public.service_listings LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public AS $$
DECLARE v public.service_listings;
BEGIN
 IF auth.uid() IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;
 IF NOT EXISTS(SELECT 1 FROM public.service_listings s JOIN public.service_businesses b ON b.id=s.business_id
  WHERE s.id=p_id AND s.owner_user_id=auth.uid() AND b.owner_user_id=auth.uid() AND b.status='approved'
  AND s.status IN('draft','rejected','paused','expired')) THEN RAISE EXCEPTION 'Service or approved business not found, or service is not eligible'; END IF;
 IF NOT EXISTS(SELECT 1 FROM public.service_images i WHERE i.service_id=p_id)
 OR NOT EXISTS(SELECT 1 FROM public.service_images i WHERE i.service_id=p_id AND i.is_cover) THEN
  RAISE EXCEPTION 'At least one service photo and a cover photo are required'; END IF;
 UPDATE public.service_listings SET status='pending_approval',reviewed_by=NULL,reviewed_at=NULL,
 rejection_reason=NULL,updated_at=now() WHERE id=p_id AND owner_user_id=auth.uid() RETURNING * INTO v;
 RETURN v;
END; $$;
CREATE OR REPLACE FUNCTION public.service_admin_review_business(p_id uuid,p_decision text,p_reason text DEFAULT NULL)
RETURNS public.service_businesses LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public AS $$
DECLARE v public.service_businesses;
BEGIN
 IF auth.uid() IS NULL OR NOT public.is_service_admin() THEN RAISE EXCEPTION 'Service administrator permission required'; END IF;
 IF p_decision NOT IN('approve','reject') THEN RAISE EXCEPTION 'Invalid decision'; END IF;
 IF p_decision='reject' AND length(btrim(coalesce(p_reason,'')))<5 THEN RAISE EXCEPTION 'Rejection reason required'; END IF;
 UPDATE public.service_businesses SET status=CASE WHEN p_decision='approve' THEN 'approved' ELSE 'rejected' END,
 reviewed_by=auth.uid(),reviewed_at=now(),rejection_reason=CASE WHEN p_decision='reject' THEN left(btrim(p_reason),1000) ELSE NULL END,
 updated_at=now() WHERE id=p_id AND status='pending_approval' RETURNING * INTO v;
 IF v.id IS NULL THEN RAISE EXCEPTION 'Business not found or not awaiting approval'; END IF; RETURN v;
END; $$;
CREATE OR REPLACE FUNCTION public.service_admin_review_listing(p_id uuid,p_decision text,p_reason text DEFAULT NULL)
RETURNS public.service_listings LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public AS $$
DECLARE v public.service_listings;
BEGIN
 IF auth.uid() IS NULL OR NOT public.is_service_admin() THEN RAISE EXCEPTION 'Service administrator permission required'; END IF;
 IF p_decision NOT IN('approve','reject') THEN RAISE EXCEPTION 'Invalid decision'; END IF;
 IF p_decision='reject' AND length(btrim(coalesce(p_reason,'')))<5 THEN RAISE EXCEPTION 'Rejection reason required'; END IF;
 IF p_decision='approve' AND (
  NOT EXISTS(SELECT 1 FROM public.service_images i WHERE i.service_id=p_id)
  OR NOT EXISTS(SELECT 1 FROM public.service_images i WHERE i.service_id=p_id AND i.is_cover)
  OR NOT EXISTS(SELECT 1 FROM public.service_listings s JOIN public.service_businesses b ON b.id=s.business_id WHERE s.id=p_id AND b.status='approved')
 ) THEN RAISE EXCEPTION 'Approved business and cover service photo required'; END IF;
 UPDATE public.service_listings SET status=CASE WHEN p_decision='approve' THEN 'active' ELSE 'rejected' END,
 reviewed_by=auth.uid(),reviewed_at=now(),expires_at=CASE WHEN p_decision='approve' THEN now()+interval '90 days' ELSE expires_at END,
 rejection_reason=CASE WHEN p_decision='reject' THEN left(btrim(p_reason),1000) ELSE NULL END,
 updated_at=now() WHERE id=p_id AND status='pending_approval' RETURNING * INTO v;
 IF v.id IS NULL THEN RAISE EXCEPTION 'Service not found or not awaiting approval'; END IF; RETURN v;
END; $$;
REVOKE ALL ON FUNCTION public.service_business_submit_for_review(uuid) FROM PUBLIC,anon;
REVOKE ALL ON FUNCTION public.service_submit_for_review(uuid) FROM PUBLIC,anon;
REVOKE ALL ON FUNCTION public.service_admin_review_business(uuid,text,text) FROM PUBLIC,anon;
REVOKE ALL ON FUNCTION public.service_admin_review_listing(uuid,text,text) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.service_business_submit_for_review(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.service_submit_for_review(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.service_admin_review_business(uuid,text,text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.service_admin_review_listing(uuid,text,text) TO authenticated;

CREATE OR REPLACE FUNCTION public.validate_service_image_object()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public,storage AS $$
DECLARE v_owner uuid;
BEGIN
 SELECT owner_user_id INTO v_owner FROM public.service_listings WHERE id=NEW.service_id;
 IF v_owner IS NULL THEN RAISE EXCEPTION 'Service not found'; END IF;
 IF auth.uid() IS NOT NULL AND NOT public.is_service_admin() AND v_owner<>auth.uid() THEN RAISE EXCEPTION 'Not your service'; END IF;
 IF NEW.storage_path !~ '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}[.](jpg|jpeg|png|webp)$'
 OR lower(split_part(NEW.storage_path,'/',1))<>NEW.service_id::text THEN RAISE EXCEPTION 'Invalid service image path'; END IF;
 IF NOT EXISTS(SELECT 1 FROM storage.objects o WHERE o.bucket_id='service-images' AND o.name=NEW.storage_path)
 THEN RAISE EXCEPTION 'Uploaded service image not found'; END IF;
 RETURN NEW;
END; $$;
REVOKE ALL ON FUNCTION public.validate_service_image_object() FROM PUBLIC,anon,authenticated;
CREATE TRIGGER trg_validate_service_image_object BEFORE INSERT OR UPDATE ON public.service_images
 FOR EACH ROW EXECUTE FUNCTION public.validate_service_image_object();

CREATE OR REPLACE FUNCTION public.requeue_service_after_image_change()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public AS $$
DECLARE v_old uuid; v_new uuid;
BEGIN
 IF TG_OP<>'INSERT' THEN v_old:=OLD.service_id; END IF;
 IF TG_OP<>'DELETE' THEN v_new:=NEW.service_id; END IF;
 IF public.is_service_admin() OR auth.role()='service_role' THEN IF TG_OP='DELETE' THEN RETURN OLD; ELSE RETURN NEW; END IF; END IF;
 UPDATE public.service_listings SET status='pending_approval',reviewed_by=NULL,reviewed_at=NULL,rejection_reason=NULL,updated_at=now()
 WHERE id=v_old AND owner_user_id=auth.uid() AND status='active';
 IF v_new IS DISTINCT FROM v_old THEN
  UPDATE public.service_listings SET status='pending_approval',reviewed_by=NULL,reviewed_at=NULL,rejection_reason=NULL,updated_at=now()
  WHERE id=v_new AND owner_user_id=auth.uid() AND status='active';
 END IF;
 IF TG_OP='DELETE' THEN RETURN OLD; ELSE RETURN NEW; END IF;
END; $$;
REVOKE ALL ON FUNCTION public.requeue_service_after_image_change() FROM PUBLIC,anon,authenticated;
CREATE TRIGGER trg_requeue_service_after_image_change AFTER INSERT OR UPDATE OR DELETE ON public.service_images
 FOR EACH ROW EXECUTE FUNCTION public.requeue_service_after_image_change();

-- Enquiry reuses Ledger Chat's canonical direct-pair workflow. A pair has one
-- direct conversation; each service enquiry is separately associated with it.
CREATE OR REPLACE FUNCTION public.service_open_chat(p_service_id uuid)
RETURNS uuid LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,auth,public AS $$
DECLARE
 v_me uuid:=auth.uid();
 v_owner uuid;
 v_business uuid;
 v_conversation uuid;
 v_chat_result jsonb;
BEGIN
 IF v_me IS NULL THEN RAISE EXCEPTION 'Login required to enquire'; END IF;

 SELECT s.owner_user_id,s.business_id INTO v_owner,v_business
 FROM public.service_listings s
 JOIN public.service_businesses b ON b.id=s.business_id
 JOIN public.service_categories c ON c.slug=s.category_slug
 WHERE s.id=p_service_id AND s.status='active' AND b.status='approved'
   AND c.is_active=true AND (s.expires_at IS NULL OR s.expires_at>now());
 IF v_owner IS NULL THEN RAISE EXCEPTION 'Service is not available'; END IF;
 IF v_owner=v_me THEN RAISE EXCEPTION 'Cannot enquire about your own service'; END IF;

 -- Serialize duplicate enquiries for this service/customer pair.
 PERFORM pg_advisory_xact_lock(hashtextextended(p_service_id::text||':'||v_me::text,0));

 IF EXISTS(
   SELECT 1 FROM public.chat_user_blocks b
   WHERE (b.blocker_id=v_me AND b.blocked_id=v_owner)
      OR (b.blocker_id=v_owner AND b.blocked_id=v_me)
 ) THEN
   RAISE EXCEPTION 'This user is unavailable for chat';
 END IF;

 -- Always pass through the canonical Chat RPC, even when this service already
 -- has a thread association. It rechecks blocks and membership/refusal state.
 -- It also reuses the existing direct pair and applies rate limits as required.
 v_chat_result := public.chat_open_direct(v_owner);
 v_conversation := (v_chat_result->>'conversation_id')::uuid;
 IF v_conversation IS NULL THEN
   RAISE EXCEPTION 'Unable to open Ledger Chat conversation';
 END IF;

 INSERT INTO public.service_chat_threads(
   service_id,business_id,conversation_id,requester_user_id,owner_user_id,created_at
 ) VALUES(p_service_id,v_business,v_conversation,v_me,v_owner,now())
 ON CONFLICT(service_id,requester_user_id) DO UPDATE
 SET business_id=EXCLUDED.business_id,
     conversation_id=EXCLUDED.conversation_id,
     owner_user_id=EXCLUDED.owner_user_id,
     created_at=EXCLUDED.created_at;
 RETURN v_conversation;
END; $$;

-- If the same customer enquires about multiple services from one owner, all
-- enquiries share that pair's canonical Chat conversation. Return the most
-- recently opened service context for the conversation.
CREATE OR REPLACE FUNCTION public.service_get_chat_context(p_conversation_id uuid)
RETURNS TABLE(service_id uuid,service_name text,business_id uuid,business_name text,
 pricing_type text,price numeric,price_unit text,city text,cover_storage_path text)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog,public AS $$
 SELECT s.id,s.service_name,b.id,b.business_name,s.pricing_type,s.price,s.price_unit,s.city,img.storage_path
 FROM public.service_chat_threads t JOIN public.service_listings s ON s.id=t.service_id
 JOIN public.service_businesses b ON b.id=t.business_id
 LEFT JOIN LATERAL(SELECT si.storage_path FROM public.service_images si WHERE si.service_id=s.id
 ORDER BY si.is_cover DESC,si.display_order,si.created_at LIMIT 1) img ON true
 WHERE t.conversation_id=p_conversation_id AND auth.uid() IN(t.requester_user_id,t.owner_user_id)
 ORDER BY t.created_at DESC
 LIMIT 1;
$$;
REVOKE ALL ON FUNCTION public.service_open_chat(uuid) FROM PUBLIC,anon;
REVOKE ALL ON FUNCTION public.service_get_chat_context(uuid) FROM PUBLIC,anon;
GRANT EXECUTE ON FUNCTION public.service_open_chat(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.service_get_chat_context(uuid) TO authenticated;

-- Private bucket; public reads only for active, approved listings.
INSERT INTO storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
VALUES('service-images','service-images',false,10485760,ARRAY['image/jpeg','image/png','image/webp'])
ON CONFLICT(id) DO UPDATE SET public=false,file_size_limit=excluded.file_size_limit,allowed_mime_types=excluded.allowed_mime_types;
DROP POLICY IF EXISTS service_images_storage_insert ON storage.objects;
DROP POLICY IF EXISTS service_images_storage_public_select ON storage.objects;
DROP POLICY IF EXISTS service_images_storage_owner_select ON storage.objects;
DROP POLICY IF EXISTS service_images_storage_owner_update ON storage.objects;
DROP POLICY IF EXISTS service_images_storage_owner_delete ON storage.objects;
CREATE POLICY service_images_storage_insert ON storage.objects FOR INSERT TO authenticated WITH CHECK(
 bucket_id='service-images' AND name ~ '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}[.](jpg|jpeg|png|webp)$'
 AND public.service_owner_can_change_images(((storage.foldername(name))[1])::uuid));
CREATE POLICY service_images_storage_public_select ON storage.objects FOR SELECT TO anon,authenticated USING(
 bucket_id='service-images' AND (storage.foldername(name))[1] ~ '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$'
 AND public.service_is_public_image(((storage.foldername(name))[1])::uuid,name));
CREATE POLICY service_images_storage_owner_select ON storage.objects FOR SELECT TO authenticated USING(
 bucket_id='service-images' AND (storage.foldername(name))[1] ~ '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$'
 AND (EXISTS(SELECT 1 FROM public.service_listings s WHERE s.id=((storage.foldername(name))[1])::uuid AND s.owner_user_id=auth.uid())
 OR public.is_service_admin()));
CREATE POLICY service_images_storage_owner_update ON storage.objects FOR UPDATE TO authenticated
 USING(bucket_id='service-images' AND name ~ '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}[.](jpg|jpeg|png|webp)$'
 AND public.service_owner_can_edit_images(((storage.foldername(name))[1])::uuid))
 WITH CHECK(bucket_id='service-images' AND name ~ '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}[.](jpg|jpeg|png|webp)$'
 AND public.service_owner_can_edit_images(((storage.foldername(name))[1])::uuid));
CREATE POLICY service_images_storage_owner_delete ON storage.objects FOR DELETE TO authenticated USING(
 bucket_id='service-images' AND name ~ '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}[.](jpg|jpeg|png|webp)$'
 AND public.service_owner_can_edit_images(((storage.foldername(name))[1])::uuid));

CREATE OR REPLACE FUNCTION public.service_expire_listings()
RETURNS integer LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public AS $$
DECLARE n integer;
BEGIN
 UPDATE public.service_listings SET status='expired',updated_at=now()
 WHERE status='active' AND expires_at IS NOT NULL AND expires_at<=now();
 GET DIAGNOSTICS n=ROW_COUNT; RETURN n;
END; $$;
REVOKE ALL ON FUNCTION public.service_expire_listings() FROM PUBLIC,anon,authenticated;
GRANT EXECUTE ON FUNCTION public.service_expire_listings() TO service_role;

COMMENT ON TABLE public.service_businesses IS 'Multiple business profiles may belong to one authenticated owner.';
COMMENT ON TABLE public.service_listings IS 'Independent, separately searchable services under business profiles.';
COMMENT ON TABLE public.service_chat_threads IS 'Service enquiry context mapped to existing Ledger Chat conversations.';
COMMENT ON TABLE public.service_admins IS 'Trusted service moderators; provisioned only by service_role tooling.';
COMMIT;

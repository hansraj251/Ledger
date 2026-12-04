-- Align Property marketplace foundation (corrected v6 security version).
BEGIN;

-- Listings are never public until an authorized property admin approves them.
-- Property enquiries reuse the existing Chat conversation tables while retaining
-- a per-property context so two users can discuss multiple properties separately.

create table if not exists public.property_admins (
  user_id uuid primary key references auth.users(id) on delete cascade,
  is_active boolean not null default true,
  created_at timestamptz not null default now(),
  created_by uuid references auth.users(id) on delete set null
);

create table if not exists public.properties (
  id uuid primary key default gen_random_uuid(),
  publisher_user_id uuid not null references auth.users(id) on delete cascade,
  publisher_type text not null check (publisher_type in ('owner','agent')),
  agency_name text,
  listing_type text not null check (listing_type in ('rent','sale')),
  property_category text not null check (property_category in ('residential','commercial','land')),
  property_type text not null,
  title text not null check (length(btrim(title)) between 5 and 120),
  description text not null check (length(btrim(description)) between 20 and 5000),
  price numeric(14,2) not null check (price > 0),
  currency_code text not null default 'INR' check (currency_code = 'INR'),
  security_deposit numeric(14,2) check (security_deposit is null or security_deposit >= 0),
  maintenance_charges numeric(14,2) check (maintenance_charges is null or maintenance_charges >= 0),
  is_price_negotiable boolean not null default false,
  area numeric(14,2) check (area is null or area > 0),
  area_unit text check (area_unit is null or area_unit in ('sq_ft','sq_yd','marla','kanal','acre')),
  bedrooms smallint check (bedrooms is null or bedrooms between 0 and 50),
  bathrooms smallint check (bathrooms is null or bathrooms between 0 and 50),
  furnishing text check (furnishing is null or furnishing in ('furnished','semi_furnished','unfurnished')),
  parking_available boolean,
  floor_number text,
  property_age_years smallint check (property_age_years is null or property_age_years between 0 and 500),
  available_from date,
  country text not null default 'India',
  state text not null,
  city text not null,
  locality text,
  pincode text check (pincode is null or pincode ~ '^[0-9]{6}$'),
  latitude double precision check (latitude is null or latitude between -90 and 90),
  longitude double precision check (longitude is null or longitude between -180 and 180),
  -- Exact street/house address is deliberately not stored in the public listing.
  status text not null default 'draft'
    check (status in ('draft','pending_approval','active','rejected','paused','rented','sold','expired')),
  rejection_reason text,
  reviewed_by uuid references auth.users(id) on delete set null,
  reviewed_at timestamptz,
  expires_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.property_images (
  id uuid primary key default gen_random_uuid(),
  property_id uuid not null references public.properties(id) on delete cascade,
  storage_path text not null unique,
  display_order integer not null default 0 check (display_order >= 0),
  is_cover boolean not null default false,
  created_at timestamptz not null default now()
);

create table if not exists public.property_favorites (
  user_id uuid not null references auth.users(id) on delete cascade,
  property_id uuid not null references public.properties(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (user_id, property_id)
);

create table if not exists public.property_reports (
  id uuid primary key default gen_random_uuid(),
  property_id uuid not null references public.properties(id) on delete cascade,
  reporter_user_id uuid not null references auth.users(id) on delete cascade,
  reason text not null check (reason in ('fake_listing','wrong_photos','incorrect_details','spam','duplicate','other')),
  details text check (details is null or length(details) <= 2000),
  status text not null default 'open' check (status in ('open','reviewing','resolved','dismissed')),
  reviewed_by uuid references auth.users(id) on delete set null,
  reviewed_at timestamptz,
  created_at timestamptz not null default now(),
  unique (property_id, reporter_user_id)
);

-- One distinct chat thread per property and buyer. The same buyer and publisher
-- may therefore have separate conversations for separate property listings.
create table if not exists public.property_chat_threads (
  id uuid primary key default gen_random_uuid(),
  property_id uuid not null references public.properties(id) on delete cascade,
  conversation_id uuid not null unique references public.chat_conversations(id) on delete cascade,
  requester_user_id uuid not null references auth.users(id) on delete cascade,
  publisher_user_id uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  unique (property_id, requester_user_id),
  check (requester_user_id <> publisher_user_id)
);

create index if not exists properties_public_search_idx
  on public.properties(status, listing_type, state, city, created_at desc);
create index if not exists properties_publisher_idx
  on public.properties(publisher_user_id, created_at desc);
create index if not exists properties_price_idx
  on public.properties(listing_type, price) where status = 'active';
create index if not exists property_images_listing_order_idx
  on public.property_images(property_id, display_order);
create unique index if not exists property_images_one_cover_per_property_idx
  on public.property_images(property_id) where is_cover = true;
create index if not exists property_reports_status_idx
  on public.property_reports(status, created_at desc);
create index if not exists property_chat_threads_requester_idx
  on public.property_chat_threads(requester_user_id, created_at desc);

alter table public.property_admins enable row level security;
alter table public.properties enable row level security;
alter table public.property_images enable row level security;
alter table public.property_favorites enable row level security;
alter table public.property_reports enable row level security;
alter table public.property_chat_threads enable row level security;

create or replace function public.is_property_admin()
returns boolean
language sql
stable
security definer
set search_path = pg_catalog, public
as $$
  select auth.uid() is not null and exists (
    select 1 from public.property_admins a
    where a.user_id = auth.uid() and a.is_active = true
  );
$$;
revoke all on function public.is_property_admin() from public;
grant execute on function public.is_property_admin() to anon, authenticated, service_role;

-- Narrow SECURITY DEFINER predicates let RLS/Storage policies verify listing
-- state without granting clients direct SELECT access to private property columns.
create or replace function public.property_is_owned(p_property_id uuid)
returns boolean
language sql stable security definer
set search_path = pg_catalog, public
as $$
  select auth.uid() is not null and exists (
    select 1 from public.properties p
    where p.id = p_property_id and p.publisher_user_id = auth.uid()
  );
$$;
-- Used by metadata and Storage RLS policies. This helper is defined before
-- policies use it, avoiding policy-time dependencies on later-created views.
create or replace function public.property_owner_can_edit_images(p_property_id uuid)
returns boolean
language sql stable security definer
set search_path = pg_catalog, public
as $$
  select auth.uid() is not null and exists (
    select 1 from public.properties p
    where p.id = p_property_id
      and p.publisher_user_id = auth.uid()
      and p.status in ('draft','pending_approval','rejected','paused','expired')
  );
$$;

create or replace function public.property_is_public_active(p_property_id uuid)
returns boolean
language sql stable security definer
set search_path = pg_catalog, public
as $$
  select exists (
    select 1 from public.properties p
    where p.id = p_property_id and p.status = 'active'
      and (p.expires_at is null or p.expires_at > now())
  );
$$;
create or replace function public.property_can_read(p_property_id uuid)
returns boolean
language sql stable security definer
set search_path = pg_catalog, public
as $$
  select public.property_is_owned(p_property_id)
      or public.property_is_public_active(p_property_id)
      or public.is_property_admin();
$$;
revoke all on function public.property_is_owned(uuid) from public;
revoke all on function public.property_owner_can_edit_images(uuid) from public;
revoke all on function public.property_is_public_active(uuid) from public;
revoke all on function public.property_can_read(uuid) from public;
grant execute on function public.property_is_owned(uuid) to authenticated;
grant execute on function public.property_owner_can_edit_images(uuid) to authenticated;
grant execute on function public.property_is_public_active(uuid) to anon, authenticated;
grant execute on function public.property_can_read(uuid) to authenticated;

-- Public visitors can read only approved, active listings. Publishers and admins
-- can read their own/moderated records through the authenticated client.
drop policy if exists properties_public_active_select on public.properties;
create policy properties_public_active_select on public.properties
for select to anon, authenticated
using (status = 'active' or publisher_user_id = auth.uid() or public.is_property_admin());

drop policy if exists properties_owner_insert on public.properties;
create policy properties_owner_insert on public.properties
for insert to authenticated
with check (publisher_user_id = auth.uid() and status in ('draft','pending_approval'));

drop policy if exists properties_owner_update on public.properties;
create policy properties_owner_update on public.properties
for update to authenticated
using (publisher_user_id = auth.uid())
with check (publisher_user_id = auth.uid());

drop policy if exists properties_owner_delete on public.properties;
create policy properties_owner_delete on public.properties
for delete to authenticated
using (publisher_user_id = auth.uid());

-- Property images are metadata only. Actual storage objects are private and will
-- be served through signed URLs in the Android/Edge Function implementation.
drop policy if exists property_images_visible_select on public.property_images;
create policy property_images_visible_select on public.property_images
for select to authenticated
using (public.property_can_read(property_id));
drop policy if exists property_images_owner_insert on public.property_images;
create policy property_images_owner_insert on public.property_images
for insert to authenticated
with check (public.property_owner_can_edit_images(property_id));
drop policy if exists property_images_owner_update on public.property_images;
create policy property_images_owner_update on public.property_images
for update to authenticated
using (public.property_owner_can_edit_images(property_id))
with check (public.property_owner_can_edit_images(property_id));
drop policy if exists property_images_owner_delete on public.property_images;
create policy property_images_owner_delete on public.property_images
for delete to authenticated
using (public.property_owner_can_edit_images(property_id));

drop policy if exists property_favorites_self_all on public.property_favorites;
create policy property_favorites_self_all on public.property_favorites
for all to authenticated
using (user_id = auth.uid())
with check (user_id = auth.uid() and public.property_is_public_active(property_id));

drop policy if exists property_reports_submit on public.property_reports;
create policy property_reports_submit on public.property_reports
for insert to authenticated
with check (reporter_user_id = auth.uid() and public.property_is_public_active(property_id));
drop policy if exists property_reports_reporter_select on public.property_reports;
create policy property_reports_reporter_select on public.property_reports
for select to authenticated
using (reporter_user_id = auth.uid() or public.is_property_admin());
drop policy if exists property_reports_admin_update on public.property_reports;
create policy property_reports_admin_update on public.property_reports
for update to authenticated
using (public.is_property_admin())
with check (public.is_property_admin());

drop policy if exists property_chat_threads_participant_select on public.property_chat_threads;
create policy property_chat_threads_participant_select on public.property_chat_threads
for select to authenticated
using (requester_user_id = auth.uid() or publisher_user_id = auth.uid());

-- Safe public projection: do not expose publisher UUIDs, moderation fields,
-- or internal storage paths through the anonymous marketplace API.
create or replace view public.property_public_listings
with (security_barrier = true)
as
select
  p.id, p.publisher_type, p.agency_name, p.listing_type, p.property_category,
  p.property_type, p.title, p.description, p.price, p.currency_code,
  p.security_deposit, p.maintenance_charges, p.is_price_negotiable,
  p.area, p.area_unit, p.bedrooms, p.bathrooms, p.furnishing,
  p.parking_available, p.floor_number, p.property_age_years, p.available_from,
  p.country, p.state, p.city, p.locality,
  p.created_at, p.updated_at, p.expires_at
from public.properties p
where p.status = 'active' and (p.expires_at is null or p.expires_at > now());

-- Public image metadata is limited to approved/active listings. Storage paths
-- contain only property/image UUIDs; storage RLS independently checks the same listing.
create or replace view public.property_public_images
with (security_barrier = true)
as
select i.property_id, i.storage_path, i.display_order, i.is_cover
from public.property_images i
join public.properties p on p.id = i.property_id
where p.status = 'active' and (p.expires_at is null or p.expires_at > now());

-- Private owner/admin read surfaces. The base properties table itself is not
-- selectable by clients, preventing authenticated users from querying exact
-- coordinates, PIN codes, or publisher identifiers for other listings.
create or replace view public.property_my_listings
with (security_barrier = true)
as
select p.* from public.properties p
where p.publisher_user_id = auth.uid();

create or replace view public.property_admin_listings
with (security_barrier = true)
as
select p.* from public.properties p
where public.is_property_admin();

revoke all on public.property_admins, public.properties, public.property_images,
  public.property_favorites, public.property_reports, public.property_chat_threads
from public, anon, authenticated;
revoke all on public.property_public_listings from public, anon, authenticated;
grant select on public.property_public_listings, public.property_public_images to anon, authenticated;
grant select, insert, update, delete on public.property_admins to service_role;
grant insert, update, delete on public.properties to authenticated;
-- Only the public identifier is selectable on the base table; private columns
-- are read through the owner/admin-filtered views.
grant select (id) on public.properties to authenticated;
grant select, insert, update, delete on public.property_images to authenticated;
grant select on public.property_my_listings, public.property_admin_listings to authenticated;
grant select, insert, delete on public.property_favorites to authenticated;
grant select, insert, update on public.property_reports to authenticated;
grant select on public.property_chat_threads to authenticated;
-- property_admins is provisioned only by trusted service-role/admin tooling.

-- Validate image metadata against a real object uploaded into the dedicated
-- private bucket. The required object path is <property UUID>/<image UUID>.<jpg|jpeg|png|webp>.
create or replace function public.validate_property_image_object()
returns trigger
language plpgsql
security definer
set search_path = pg_catalog, public, storage
as $$
declare
  v_publisher uuid;
  v_status text;
begin
  select p.publisher_user_id, p.status
    into v_publisher, v_status
  from public.properties p
  where p.id = new.property_id;

  if v_publisher is null then
    raise exception 'Property not found';
  end if;

  if auth.uid() is not null and not public.is_property_admin() and v_publisher <> auth.uid() then
    raise exception 'You cannot attach images to another user property';
  end if;

  if new.storage_path !~ '^[0-9a-fA-F-]{36}/[0-9a-fA-F-]{36}[.](jpg|jpeg|png|webp)$'
     or split_part(new.storage_path, '/', 1) <> new.property_id::text then
    raise exception 'Invalid property image storage path';
  end if;

  if not exists (
    select 1 from storage.objects o
    where o.bucket_id = 'property-images' and o.name = new.storage_path
  ) then
    raise exception 'Uploaded property image was not found';
  end if;

  return new;
end;
$$;

revoke all on function public.validate_property_image_object() from public, anon, authenticated;
drop trigger if exists trg_validate_property_image_object on public.property_images;
create trigger trg_validate_property_image_object
before insert or update on public.property_images
for each row execute function public.validate_property_image_object();

-- Any owner-side gallery change on an active listing sends it back to review.
create or replace function public.requeue_property_after_image_change()
returns trigger
language plpgsql
security definer
set search_path = pg_catalog, public
as $$
declare
  v_old_property_id uuid;
  v_new_property_id uuid;
begin
  if tg_op <> 'INSERT' then
    v_old_property_id := old.property_id;
  end if;
  if tg_op <> 'DELETE' then
    v_new_property_id := new.property_id;
  end if;

  if public.is_property_admin() or auth.role() = 'service_role' then
    if tg_op = 'DELETE' then return old; else return new; end if;
  end if;

  -- Requeue both sides when metadata is moved between properties.
  update public.properties
     set status = 'pending_approval', reviewed_by = null, reviewed_at = null,
         rejection_reason = null, updated_at = now()
   where id = v_old_property_id
     and publisher_user_id = auth.uid()
     and status = 'active';

  if v_new_property_id is distinct from v_old_property_id then
    update public.properties
       set status = 'pending_approval', reviewed_by = null, reviewed_at = null,
           rejection_reason = null, updated_at = now()
     where id = v_new_property_id
       and publisher_user_id = auth.uid()
       and status = 'active';
  end if;

  if tg_op = 'DELETE' then return old; else return new; end if;
end;
$$;

revoke all on function public.requeue_property_after_image_change() from public, anon, authenticated;
drop trigger if exists trg_requeue_property_after_image_change on public.property_images;
create trigger trg_requeue_property_after_image_change
after insert or update or delete on public.property_images
for each row execute function public.requeue_property_after_image_change();

-- Enforce approval on the server. Owners cannot directly publish a listing or
-- forge moderation metadata. Editing an already active listing sends it back to
-- pending approval so materially changed photos/details/expiry are reviewed again.
create or replace function public.enforce_property_moderation()
returns trigger
language plpgsql
security definer
set search_path = pg_catalog, public
as $$
begin
  if auth.role() = 'service_role' or public.is_property_admin() then
    if tg_op = 'INSERT' then
      if new.status = 'active' then
        raise exception 'New property listings must be submitted for approval';
      end if;
    end if;
    new.updated_at := now();
    return new;
  end if;

  if tg_op = 'INSERT' then
    new.publisher_user_id := auth.uid();
    if new.status not in ('draft','pending_approval') then
      raise exception 'New listings must be saved as draft or submitted for approval';
    end if;
    new.reviewed_by := null;
    new.reviewed_at := null;
    new.rejection_reason := null;
    new.created_at := now();
    new.updated_at := now();
    return new;
  end if;

  if new.publisher_user_id <> old.publisher_user_id
     or new.reviewed_by is distinct from old.reviewed_by
     or new.reviewed_at is distinct from old.reviewed_at
     or new.rejection_reason is distinct from old.rejection_reason then
    raise exception 'Publisher and moderation fields cannot be changed by the listing owner';
  end if;

  if new.status is distinct from old.status then
    if new.status not in ('paused','rented','sold','pending_approval') then
      raise exception 'Only an administrator can approve or reject a property';
    end if;
  end if;

  if old.status = 'active'
     and new.status not in ('paused','rented','sold')
     and (to_jsonb(new) - array['updated_at','status','reviewed_by','reviewed_at','rejection_reason'])
         is distinct from
         (to_jsonb(old) - array['updated_at','status','reviewed_by','reviewed_at','rejection_reason']) then
    new.status := 'pending_approval';
    new.reviewed_by := null;
    new.reviewed_at := null;
  end if;

  new.updated_at := now();
  return new;
end;
$$;

drop trigger if exists trg_enforce_property_moderation on public.properties;
create trigger trg_enforce_property_moderation
before insert or update on public.properties
for each row execute function public.enforce_property_moderation();

-- Explicit submission keeps drafts private until the owner submits them.
create or replace function public.property_submit_for_review(p_property_id uuid)
returns public.properties
language plpgsql
security definer
set search_path = pg_catalog, public
as $$
declare
  v_property public.properties;
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;

  if not exists (
    select 1 from public.properties p
    where p.id = p_property_id and p.publisher_user_id = auth.uid()
      and p.status in ('draft','rejected','paused','expired')
  ) then
    raise exception 'Property is not eligible for submission';
  end if;

  if not exists (select 1 from public.property_images i where i.property_id = p_property_id)
     or not exists (select 1 from public.property_images i where i.property_id = p_property_id and i.is_cover) then
    raise exception 'At least one property photo and one cover photo are required';
  end if;

  update public.properties
     set status = 'pending_approval', rejection_reason = null,
         reviewed_by = null, reviewed_at = null, updated_at = now()
   where id = p_property_id and publisher_user_id = auth.uid()
   returning * into v_property;
  return v_property;
end;
$$;
revoke all on function public.property_submit_for_review(uuid) from public, anon;
grant execute on function public.property_submit_for_review(uuid) to authenticated;

create or replace function public.property_admin_review(
  p_property_id uuid,
  p_decision text,
  p_rejection_reason text default null
)
returns public.properties
language plpgsql
security definer
set search_path = pg_catalog, public
as $$
declare
  v_property public.properties;
begin
  if auth.uid() is null or not public.is_property_admin() then
    raise exception 'Property administrator permission required';
  end if;
  if p_decision is null or p_decision not in ('approve','reject') then
    raise exception 'Invalid moderation decision';
  end if;
  if p_decision = 'reject' and length(btrim(coalesce(p_rejection_reason,''))) < 5 then
    raise exception 'A rejection reason is required';
  end if;

  if p_decision = 'approve' and (
    not exists (select 1 from public.property_images i where i.property_id = p_property_id)
    or not exists (select 1 from public.property_images i where i.property_id = p_property_id and i.is_cover)
  ) then
    raise exception 'At least one property photo and one cover photo are required before approval';
  end if;

  update public.properties
  set status = case when p_decision = 'approve' then 'active' else 'rejected' end,
      reviewed_by = auth.uid(),
      reviewed_at = now(),
      expires_at = case when p_decision = 'approve' then now() + interval '90 days' else expires_at end,
      rejection_reason = case when p_decision = 'reject' then left(btrim(p_rejection_reason),1000) else null end,
      updated_at = now()
  where id = p_property_id and status = 'pending_approval'
  returning * into v_property;

  if v_property.id is null then
    raise exception 'Property not found or not awaiting approval';
  end if;
  return v_property;
end;
$$;
revoke all on function public.property_admin_review(uuid,text,text) from public, anon;
grant execute on function public.property_admin_review(uuid,text,text) to authenticated;

create or replace function public.property_open_chat(p_property_id uuid)
returns uuid
language plpgsql
security definer
set search_path = pg_catalog, auth, public
as $$
declare
  v_me uuid := auth.uid();
  v_publisher uuid;
  v_conversation_id uuid;
begin
  if v_me is null then raise exception 'Login required to contact the publisher'; end if;

  select publisher_user_id into v_publisher
  from public.properties
  where id = p_property_id and status = 'active'
    and (expires_at is null or expires_at > now());
  if v_publisher is null then raise exception 'Property is not currently available'; end if;
  if v_publisher = v_me then raise exception 'You cannot contact yourself about your own listing'; end if;

  -- Respect the same bilateral block list used by Ledger Chat before creating
  -- a conversation. chat_send_message() independently rechecks blocks on send.
  -- Serialize simultaneous taps for this buyer/property pair before checking
  -- blocks and creating the thread.
  perform pg_advisory_xact_lock(
    hashtextextended(p_property_id::text || ':' || v_me::text, 0)
  );

  if exists (
    select 1 from public.chat_user_blocks b
    where (b.blocker_id = v_me and b.blocked_id = v_publisher)
       or (b.blocker_id = v_publisher and b.blocked_id = v_me)
  ) then
    raise exception 'This user is unavailable for chat';
  end if;

  select conversation_id into v_conversation_id
  from public.property_chat_threads
  where property_id = p_property_id and requester_user_id = v_me;
  if v_conversation_id is not null then return v_conversation_id; end if;

  -- Reuse Ledger Chat's existing server-side action throttle.
  perform public.chat_consume_action_limit('direct_request', 20, 600);

  insert into public.chat_conversations(conversation_type, created_by)
  values ('direct', v_me)
  returning id into v_conversation_id;

  insert into public.chat_conversation_members(conversation_id,user_id,membership_status,category)
  values
    (v_conversation_id,v_me,'accepted','personal'),
    (v_conversation_id,v_publisher,'accepted','personal');

  insert into public.property_chat_threads(property_id,conversation_id,requester_user_id,publisher_user_id)
  values (p_property_id,v_conversation_id,v_me,v_publisher);

  return v_conversation_id;
end;
$$;
revoke all on function public.property_open_chat(uuid) from public, anon;
grant execute on function public.property_open_chat(uuid) to authenticated;

create or replace function public.property_get_chat_context(p_conversation_id uuid)
returns table (
  property_id uuid,
  property_title text,
  listing_type text,
  price numeric,
  city text,
  cover_storage_path text
)
language sql
stable
security definer
set search_path = pg_catalog, public
as $$
  select p.id, p.title, p.listing_type, p.price, p.city, img.storage_path
  from public.property_chat_threads t
  join public.properties p on p.id = t.property_id
  left join lateral (
    select pi.storage_path from public.property_images pi
    where pi.property_id = p.id
    order by pi.is_cover desc, pi.display_order asc, pi.created_at asc
    limit 1
  ) img on true
  where t.conversation_id = p_conversation_id
    and auth.uid() in (t.requester_user_id, t.publisher_user_id);
$$;
revoke all on function public.property_get_chat_context(uuid) from public, anon;
grant execute on function public.property_get_chat_context(uuid) to authenticated;

-- Private property media bucket. Object reads are permitted by Storage RLS only
-- for active approved listings; pending images remain private.
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
  'property-images',
  'property-images',
  false,
  10485760,
  array['image/jpeg','image/png','image/webp']
)
on conflict (id) do update set
  public = false,
  file_size_limit = excluded.file_size_limit,
  allowed_mime_types = excluded.allowed_mime_types;

drop policy if exists property_images_storage_owner_insert on storage.objects;
create policy property_images_storage_owner_insert on storage.objects
for insert to authenticated
with check (
  bucket_id = 'property-images'
  and name ~ '^[0-9a-fA-F-]{8}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{12}/[0-9a-fA-F-]{8}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{12}[.](jpg|jpeg|png|webp)$'
  and public.property_owner_can_edit_images(((storage.foldername(name))[1])::uuid)
);
drop policy if exists property_images_storage_owner_select on storage.objects;
drop policy if exists property_images_storage_public_active_select on storage.objects;
create policy property_images_storage_public_active_select on storage.objects
for select to anon, authenticated
using (
  bucket_id = 'property-images'
  and (storage.foldername(name))[1] ~ '^[0-9a-fA-F-]{36}$'
  and public.property_is_public_active(((storage.foldername(name))[1])::uuid)
);
create policy property_images_storage_owner_select on storage.objects
for select to authenticated
using (
  bucket_id = 'property-images'
  and (storage.foldername(name))[1] ~ '^[0-9a-fA-F-]{36}$'
  and (
    public.property_is_owned(((storage.foldername(name))[1])::uuid)
    or public.is_property_admin()
  )
);
drop policy if exists property_images_storage_owner_update on storage.objects;
create policy property_images_storage_owner_update on storage.objects
for update to authenticated
using (
  bucket_id = 'property-images'
  and name ~ '^[0-9a-fA-F-]{8}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{12}/[0-9a-fA-F-]{8}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{12}[.](jpg|jpeg|png|webp)$'
  and public.property_owner_can_edit_images(((storage.foldername(name))[1])::uuid)
)
with check (
  bucket_id = 'property-images'
  and name ~ '^[0-9a-fA-F-]{8}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{12}/[0-9a-fA-F-]{8}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{12}[.](jpg|jpeg|png|webp)$'
  and public.property_owner_can_edit_images(((storage.foldername(name))[1])::uuid)
);
drop policy if exists property_images_storage_owner_delete on storage.objects;
create policy property_images_storage_owner_delete on storage.objects
for delete to authenticated
using (
  bucket_id = 'property-images'
  and name ~ '^[0-9a-fA-F-]{8}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{12}/[0-9a-fA-F-]{8}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{4}-[0-9a-fA-F-]{12}[.](jpg|jpeg|png|webp)$'
  and public.property_owner_can_edit_images(((storage.foldername(name))[1])::uuid)
);

-- Scheduled expiry worker. Configure Supabase Cron to call this function daily.
create or replace function public.property_expire_listings()
returns integer
language plpgsql
security definer
set search_path = pg_catalog, public
as $$
declare
  v_count integer;
begin
  update public.properties
     set status = 'expired', updated_at = now()
   where status = 'active' and expires_at is not null and expires_at <= now();
  get diagnostics v_count = row_count;
  return v_count;
end;
$$;
revoke all on function public.property_expire_listings() from public, anon, authenticated;
grant execute on function public.property_expire_listings() to service_role;

comment on table public.properties is 'Align Property marketplace listings. Only active, admin-approved listings are public.';
comment on table public.property_admins is 'Trusted property moderation administrators; provisioned outside client access.';
comment on table public.property_chat_threads is 'Per-property chat context mapped to existing Ledger Chat conversations.';

COMMIT;

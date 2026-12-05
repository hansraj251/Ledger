-- Distinguish ordinary property listings from generic marketplace items.
-- Existing rows are preserved and receive listing_kind = 'property'.

alter table public.properties
    add column if not exists listing_kind text not null default 'property';

do $$
begin
    if not exists (
        select 1
        from pg_constraint
        where conrelid = 'public.properties'::regclass
          and conname = 'properties_listing_kind_check'
    ) then
        alter table public.properties
            add constraint properties_listing_kind_check
            check (listing_kind in ('property', 'item'));
    end if;
end;
$$;

-- Keep all existing public-view columns in their original order.
-- Append listing_kind at the end for CREATE OR REPLACE VIEW compatibility.
create or replace view public.property_public_listings
with (security_barrier = true)
as
select
    p.id,
    p.publisher_type,
    p.agency_name,
    p.listing_type,
    p.property_category,
    p.property_type,
    p.title,
    p.description,
    p.price,
    p.currency_code,
    p.security_deposit,
    p.maintenance_charges,
    p.is_price_negotiable,
    p.area,
    p.area_unit,
    p.bedrooms,
    p.bathrooms,
    p.furnishing,
    p.parking_available,
    p.floor_number,
    p.property_age_years,
    p.available_from,
    p.country,
    p.state,
    p.city,
    p.locality,
    p.created_at,
    p.updated_at,
    p.expires_at,
    p.listing_kind
from public.properties p
where p.status = 'active'
  and (p.expires_at is null or p.expires_at > now());

comment on column public.properties.listing_kind is
    'Marketplace listing type: property for real estate, item for general goods.';

-- Refresh owner/admin views to expose listing_kind.
create or replace view public.property_my_listings
with (security_barrier = true)
as
select p.*
from public.properties p
where p.publisher_user_id = auth.uid();

create or replace view public.property_admin_listings
with (security_barrier = true)
as
select p.*
from public.properties p
where public.is_property_admin();

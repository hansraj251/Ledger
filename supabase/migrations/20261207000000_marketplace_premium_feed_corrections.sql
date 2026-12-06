-- Correct Marketplace Premium aggregation, property-only filters, and mixed-feed nearby services.
-- This is additive and replaces the original 13-argument RPC with a 16-argument RPC.

-- Public service listing view must be read-only for client roles.
REVOKE ALL PRIVILEGES ON TABLE public.service_public_listings
FROM PUBLIC, anon, authenticated;

GRANT SELECT ON TABLE public.service_public_listings
TO anon, authenticated;


drop function if exists public.marketplace_unified_feed(
    integer, integer, text, text, text, text, text, text, text, numeric, numeric, integer, text
);

create or replace function public.marketplace_unified_feed(
    p_offset integer default 0,
    p_page_size integer default 10,
    p_search text default '',
    p_state text default '',
    p_city text default '',
    p_listing_kind text default 'all',
    p_listing_type text default 'all',
    p_category text default 'all',
    p_property_type text default '',
    p_min_price numeric default null,
    p_max_price numeric default null,
    p_min_bedrooms integer default null,
    p_sort_order text default 'newest',
    p_nearby_latitude double precision default null,
    p_nearby_longitude double precision default null,
    p_nearby_radius_km numeric default 25
)
returns table (
    listing_kind text,
    listing_id uuid,
    is_premium boolean,
    created_at timestamptz,
    payload jsonb
)
language sql
stable
security definer
set search_path = public, pg_temp
as $$
    with candidates as (
        select
            case when pv.listing_kind = 'item' then 'item' else 'property' end as listing_kind,
            pv.id as listing_id,
            exists (
                select 1
                from public.marketplace_purchases mp
                where mp.user_id = p.publisher_user_id
                  and mp.entitlement_type = 'subscription'
                  and mp.status in ('active', 'grace_period', 'canceled')
                  and mp.expires_at > now()
            ) as is_premium,
            pv.created_at,
            to_jsonb(pv) as payload
        from public.property_public_listings pv
        join public.properties p on p.id = pv.id
        where (coalesce(trim(p_search), '') = '' or
               concat_ws(' ', pv.title, pv.property_type, pv.city, pv.state, pv.locality, pv.description)
                   ilike '%' || trim(p_search) || '%')
          and (coalesce(trim(p_state), '') = '' or pv.state ilike '%' || trim(p_state) || '%')
          and (coalesce(trim(p_city), '') = '' or pv.city ilike '%' || trim(p_city) || '%')
          and (coalesce(p_listing_kind, 'all') = 'all' or pv.listing_kind = p_listing_kind)
          -- Listing type applies to real-estate properties, never generic items.
          and (coalesce(p_listing_type, 'all') = 'all'
               or pv.listing_kind = 'item'
               or pv.listing_type = p_listing_type)
          and (coalesce(p_category, 'all') = 'all' or pv.property_category = p_category)
          and (coalesce(trim(p_property_type), '') = '' or pv.property_type ilike '%' || trim(p_property_type) || '%')
          and (p_min_price is null or pv.price >= p_min_price)
          and (p_max_price is null or pv.price <= p_max_price)
          and (p_min_bedrooms is null or pv.bedrooms >= p_min_bedrooms)

        union all

        select
            'services'::text as listing_kind,
            sv.id as listing_id,
            exists (
                select 1
                from public.marketplace_purchases mp
                where mp.user_id = s.owner_user_id
                  and mp.entitlement_type = 'subscription'
                  and mp.status in ('active', 'grace_period', 'canceled')
                  and mp.expires_at > now()
            ) as is_premium,
            sv.created_at,
            to_jsonb(sv) as payload
        from public.service_public_listings sv
        join public.service_listings s on s.id = sv.id
        cross join lateral (
            select 6371.0088 * 2 * asin(sqrt(least(1.0, greatest(0.0,
                power(sin(radians(s.latitude - p_nearby_latitude) / 2), 2)
                + cos(radians(p_nearby_latitude)) * cos(radians(s.latitude))
                * power(sin(radians(s.longitude - p_nearby_longitude) / 2), 2)
            )))) as distance_km
        ) nearby_distance
        where (coalesce(trim(p_search), '') = '' or
               concat_ws(' ', sv.service_name, sv.description, sv.business_name,
                         sv.category_name, sv.city, sv.state, sv.locality)
                   ilike '%' || trim(p_search) || '%')
          and (coalesce(trim(p_state), '') = '' or sv.state ilike '%' || trim(p_state) || '%')
          and (coalesce(trim(p_city), '') = '' or sv.city ilike '%' || trim(p_city) || '%')
          and (coalesce(p_listing_kind, 'all') in ('all', 'services'))
          -- Property-specific filters must not silently remove services from All.
          and (coalesce(p_listing_kind, 'all') <> 'services'
               or coalesce(p_category, 'all') = 'all'
               or sv.category_slug = p_category)
          and (coalesce(p_listing_kind, 'all') <> 'services'
               or p_min_price is null or sv.price >= p_min_price)
          and (coalesce(p_listing_kind, 'all') <> 'services'
               or p_max_price is null or sv.price <= p_max_price)

          -- When nearby coordinates are supplied, filter service rows by the same
          -- in-person distance rule used by service_search_nearby. Properties remain global.
          and (
              (p_nearby_latitude is null and p_nearby_longitude is null)
              or (
                  p_nearby_latitude between -90 and 90
                  and p_nearby_longitude between -180 and 180
                  and p_nearby_radius_km between 1 and 100
                  and s.service_mode <> 'online'
                  and s.latitude is not null
                  and s.longitude is not null
                  -- Bounding box prefilter before exact Haversine distance.
                  and s.latitude between
                      p_nearby_latitude - (p_nearby_radius_km::double precision / 110.574)
                      and p_nearby_latitude + (p_nearby_radius_km::double precision / 110.574)
                  and s.longitude between
                      p_nearby_longitude - (
                          p_nearby_radius_km::double precision /
                          (111.320 * greatest(abs(cos(radians(p_nearby_latitude))), 0.01))
                      )
                      and p_nearby_longitude + (
                          p_nearby_radius_km::double precision /
                          (111.320 * greatest(abs(cos(radians(p_nearby_latitude))), 0.01))
                      )
                  and nearby_distance.distance_km <= p_nearby_radius_km::double precision
                  and (
                      s.service_mode <> 'at_customer'
                      or s.service_radius_km::double precision >= nearby_distance.distance_km
                  )
              )
          )
    )
    select c.listing_kind, c.listing_id, c.is_premium, c.created_at, c.payload
    from candidates c
    order by c.is_premium desc,
             case when coalesce(p_sort_order, 'newest') = 'price_low'
                  then (c.payload->>'price')::numeric end asc nulls last,
             case when coalesce(p_sort_order, 'newest') = 'price_high'
                  then (c.payload->>'price')::numeric end desc nulls last,
             c.created_at desc, c.listing_id asc, c.listing_kind asc
    offset greatest(coalesce(p_offset, 0), 0)
    limit least(greatest(coalesce(p_page_size, 10), 1), 50);
$$;

revoke all on function public.marketplace_unified_feed(
    integer, integer, text, text, text, text, text, text, text,
    numeric, numeric, integer, text, double precision, double precision, numeric
) from public;

grant execute on function public.marketplace_unified_feed(
    integer, integer, text, text, text, text, text, text, text,
    numeric, numeric, integer, text, double precision, double precision, numeric
) to anon, authenticated;

comment on function public.marketplace_unified_feed(
    integer, integer, text, text, text, text, text, text, text,
    numeric, numeric, integer, text, double precision, double precision, numeric
) is
'Premium-first global Marketplace feed for properties, items and services. Property-only filters do not remove service rows in All mode; optional coordinates filter only service rows for nearby search.';

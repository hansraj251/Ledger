-- Marketplace Premium entitlement + globally ranked mixed listing feed.
-- This migration does not modify existing Ledger app Premium or Drive binding logic.

create table if not exists public.marketplace_purchases (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    product_id text not null check (product_id = 'ledger_premium_yearly'),
    entitlement_type text not null check (entitlement_type = 'subscription'),
    purchase_token_hash text not null unique,
    purchase_order_id text,
    purchase_time timestamptz,
    status text not null check (status in (
        'active', 'grace_period', 'canceled', 'expired', 'on_hold', 'paused', 'pending', 'revoked'
    )),
    expires_at timestamptz,
    verified_at timestamptz not null default now(),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),

    CONSTRAINT marketplace_purchases_product_entitlement_check
    CHECK (
        product_id = 'ledger_premium_yearly'
        AND entitlement_type = 'subscription'
    )
);

create index if not exists marketplace_purchases_user_entitlement_idx
    on public.marketplace_purchases (user_id, status, expires_at, verified_at desc);

alter table public.marketplace_purchases enable row level security;
revoke all on public.marketplace_purchases from public, anon, authenticated;
grant all on public.marketplace_purchases to service_role;

-- Atomic claim: a Play purchase token can never be reassigned to another Supabase user.
-- Returns the owning user only when the token is newly claimed or already belongs to p_user_id.
create or replace function public.claim_marketplace_purchase(
    p_user_id uuid,
    p_product_id text,
    p_entitlement_type text,
    p_purchase_token_hash text,
    p_purchase_order_id text,
    p_purchase_time timestamptz,
    p_status text,
    p_expires_at timestamptz
)
returns table (user_id uuid)
language sql
security definer
set search_path = public, pg_temp
as $$
    insert into public.marketplace_purchases as existing (
        user_id, product_id, entitlement_type, purchase_token_hash,
        purchase_order_id, purchase_time, status, expires_at,
        verified_at, updated_at
    ) values (
        p_user_id, p_product_id, p_entitlement_type, p_purchase_token_hash,
        p_purchase_order_id, p_purchase_time, p_status, p_expires_at,
        now(), now()
    )
    on conflict (purchase_token_hash) do update set
        product_id = excluded.product_id,
        entitlement_type = excluded.entitlement_type,
        purchase_order_id = excluded.purchase_order_id,
        purchase_time = excluded.purchase_time,
        status = excluded.status,
        expires_at = excluded.expires_at,
        verified_at = now(),
        updated_at = now()
    where existing.user_id = excluded.user_id
    returning existing.user_id;
$$;

revoke all on function public.claim_marketplace_purchase(uuid, text, text, text, text, timestamptz, text, timestamptz)
    from public, anon, authenticated;
grant execute on function public.claim_marketplace_purchase(uuid, text, text, text, text, timestamptz, text, timestamptz)
    to service_role;

-- One globally ordered page across properties, other items and services.
-- Payloads come from the existing public views, preserving their public-field projections
-- and current visibility predicates. Owner IDs are never returned to the client.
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
    p_sort_order text default 'newest'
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
          and (coalesce(p_listing_type, 'all') = 'all' or p_listing_kind = 'item' or pv.listing_type = p_listing_type)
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
        where (coalesce(trim(p_search), '') = '' or
               concat_ws(' ', sv.service_name, sv.description, sv.business_name,
                         sv.category_name, sv.city, sv.state, sv.locality)
                   ilike '%' || trim(p_search) || '%')
          and (coalesce(trim(p_state), '') = '' or sv.state ilike '%' || trim(p_state) || '%')
          and (coalesce(trim(p_city), '') = '' or sv.city ilike '%' || trim(p_city) || '%')
          and (coalesce(p_listing_kind, 'all') in ('all', 'services'))
          and (coalesce(p_category, 'all') = 'all' or sv.category_slug = p_category)
          and (coalesce(trim(p_property_type), '') = '')
          and (p_min_price is null or sv.price >= p_min_price)
          and (p_max_price is null or sv.price <= p_max_price)
          and p_min_bedrooms is null
    )
    select c.listing_kind, c.listing_id, c.is_premium, c.created_at, c.payload
    from candidates c
    order by c.is_premium desc,
             case when coalesce(p_sort_order, 'newest') = 'price_low' then (c.payload->>'price')::numeric end asc nulls last,
             case when coalesce(p_sort_order, 'newest') = 'price_high' then (c.payload->>'price')::numeric end desc nulls last,
             c.created_at desc, c.listing_id asc
    offset greatest(coalesce(p_offset, 0), 0)
    limit least(greatest(coalesce(p_page_size, 10), 1), 50);
$$;

revoke all on function public.marketplace_unified_feed(integer, integer, text, text, text, text, text, text, text, numeric, numeric, integer, text) from public;
grant execute on function public.marketplace_unified_feed(integer, integer, text, text, text, text, text, text, text, numeric, numeric, integer, text) to anon, authenticated;

comment on table public.marketplace_purchases is
    'Server-verified Google Play purchase tokens for Marketplace Premium only; raw purchase tokens are never stored.';
comment on function public.marketplace_unified_feed(integer, integer, text, text, text, text, text, text, text, numeric, numeric, integer, text) is
    'Mixed global Marketplace feed ordered by verified Premium entitlement then recency, with global offset pagination.';

-- Supplier connections and secure Purchase Order workflow for Align Ledger.
-- All mutations are performed through SECURITY DEFINER RPCs. Clients only receive
-- SELECT access to rows in which the authenticated user is a participant.

create table if not exists public.supplier_connections (
    id uuid primary key default gen_random_uuid(),
    buyer_user_id uuid not null references auth.users(id) on delete cascade,
    supplier_user_id uuid references auth.users(id) on delete set null,
    supplier_name text not null,
    supplier_email text not null,
    supplier_email_normalized text not null,
    status text not null default 'pending'
        check (status in ('pending', 'accepted', 'rejected')),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    accepted_at timestamptz,
    constraint supplier_connections_buyer_email_unique
        unique (buyer_user_id, supplier_email_normalized),
    constraint supplier_connections_not_self
        check (supplier_user_id is null or supplier_user_id <> buyer_user_id)
);

create index if not exists supplier_connections_supplier_pending_idx
    on public.supplier_connections(supplier_email_normalized, created_at desc)
    where status = 'pending';

create index if not exists supplier_connections_buyer_status_idx
    on public.supplier_connections(buyer_user_id, status, created_at desc);

create index if not exists supplier_connections_supplier_status_idx
    on public.supplier_connections(supplier_user_id, status, created_at desc);

create table if not exists public.supplier_purchase_orders (
    id uuid primary key default gen_random_uuid(),
    connection_id uuid not null references public.supplier_connections(id) on delete restrict,
    buyer_user_id uuid not null references auth.users(id) on delete cascade,
    supplier_user_id uuid not null references auth.users(id) on delete cascade,
    sender_name text not null default '',
    supplier_name text not null,
    supplier_email text not null,
    note text not null default '',
    status text not null default 'sent'
        check (status in (
            'sent',
            'awaiting_sender_approval',
            'pending_delivery',
            'rejected',
            'delivered',
            'cancelled'
        )),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    responded_at timestamptz,
    completed_at timestamptz
);

create index if not exists supplier_purchase_orders_buyer_idx
    on public.supplier_purchase_orders(buyer_user_id, created_at desc);

create index if not exists supplier_purchase_orders_supplier_idx
    on public.supplier_purchase_orders(supplier_user_id, created_at desc);

create table if not exists public.supplier_purchase_order_items (
    id uuid primary key default gen_random_uuid(),
    order_id uuid not null references public.supplier_purchase_orders(id) on delete cascade,
    item_name text not null,
    description text not null default '',
    unit text not null,
    requested_quantity numeric(14,3) not null check (requested_quantity > 0),
    supplier_quantity numeric(14,3) not null check (supplier_quantity >= 0),
    approved_quantity numeric(14,3) not null check (approved_quantity >= 0),
    created_at timestamptz not null default now()
);

create index if not exists supplier_purchase_order_items_order_idx
    on public.supplier_purchase_order_items(order_id, created_at);

alter table public.supplier_connections enable row level security;
alter table public.supplier_purchase_orders enable row level security;
alter table public.supplier_purchase_order_items enable row level security;

drop policy if exists supplier_connections_participant_select
    on public.supplier_connections;
create policy supplier_connections_participant_select
    on public.supplier_connections
    for select to authenticated
    using (
        buyer_user_id = auth.uid()
        or supplier_user_id = auth.uid()
    );

drop policy if exists supplier_purchase_orders_participant_select
    on public.supplier_purchase_orders;
create policy supplier_purchase_orders_participant_select
    on public.supplier_purchase_orders
    for select to authenticated
    using (
        buyer_user_id = auth.uid()
        or supplier_user_id = auth.uid()
    );

drop policy if exists supplier_purchase_order_items_participant_select
    on public.supplier_purchase_order_items;
create policy supplier_purchase_order_items_participant_select
    on public.supplier_purchase_order_items
    for select to authenticated
    using (
        exists (
            select 1
              from public.supplier_purchase_orders o
             where o.id = order_id
               and (
                   o.buyer_user_id = auth.uid()
                   or o.supplier_user_id = auth.uid()
               )
        )
    );

revoke all on table public.supplier_connections from anon, authenticated;
revoke all on table public.supplier_purchase_orders from anon, authenticated;
revoke all on table public.supplier_purchase_order_items from anon, authenticated;
grant select on table public.supplier_connections to authenticated;
grant select on table public.supplier_purchase_orders to authenticated;
grant select on table public.supplier_purchase_order_items to authenticated;

create or replace function public.create_supplier_invite(
    p_supplier_name text,
    p_supplier_email text
)
returns uuid
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_buyer_id uuid := auth.uid();
    v_supplier_id uuid;
    v_email text := lower(btrim(coalesce(p_supplier_email, '')));
    v_name text := btrim(coalesce(p_supplier_name, ''));
    v_connection_id uuid;
begin
    if v_buyer_id is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;
    if v_name = '' then
        raise exception 'Supplier name is required' using errcode = '22023';
    end if;
    if v_email = '' or position('@' in v_email) <= 1 then
        raise exception 'A valid supplier Gmail is required' using errcode = '22023';
    end if;

    select u.id
      into v_supplier_id
      from auth.users u
     where lower(btrim(u.email)) = v_email
       and u.email_confirmed_at is not null
     order by u.created_at
     limit 1;

    if v_supplier_id = v_buyer_id then
        raise exception 'You cannot add your own account as a supplier'
            using errcode = '22023';
    end if;

    insert into public.supplier_connections (
        buyer_user_id,
        supplier_user_id,
        supplier_name,
        supplier_email,
        supplier_email_normalized,
        status
    )
    values (
        v_buyer_id,
        v_supplier_id,
        v_name,
        btrim(p_supplier_email),
        v_email,
        'pending'
    )
    on conflict (buyer_user_id, supplier_email_normalized)
    do update set
        supplier_name = excluded.supplier_name,
        supplier_email = excluded.supplier_email,
        supplier_user_id = coalesce(
            public.supplier_connections.supplier_user_id,
            excluded.supplier_user_id
        ),
        status = case
            when public.supplier_connections.status = 'rejected' then 'pending'
            else public.supplier_connections.status
        end,
        updated_at = now()
    returning id into v_connection_id;

    return v_connection_id;
end;
$$;

create or replace function public.get_my_supplier_invites()
returns table (
    invite_id uuid,
    buyer_name text,
    buyer_email text,
    supplier_name text,
    supplier_email text,
    created_at timestamptz
)
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_email text;
begin
    if v_user_id is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;

    select lower(btrim(u.email))
      into v_email
      from auth.users u
     where u.id = v_user_id
       and u.email_confirmed_at is not null;

    if v_email is null or v_email = '' then
        raise exception 'A verified Google account email is required'
            using errcode = '42501';
    end if;

    return query
    select
        c.id,
        coalesce(
            nullif(btrim(buyer.raw_user_meta_data ->> 'full_name'), ''),
            nullif(btrim(buyer.raw_user_meta_data ->> 'name'), ''),
            buyer.email,
            'Ledger user'
        )::text,
        coalesce(buyer.email, '')::text,
        c.supplier_name,
        c.supplier_email,
        c.created_at
    from public.supplier_connections c
    join auth.users buyer on buyer.id = c.buyer_user_id
    where c.supplier_email_normalized = v_email
      and c.status = 'pending'
      and (c.supplier_user_id is null or c.supplier_user_id = v_user_id)
    order by c.created_at desc;
end;
$$;

create or replace function public.accept_my_supplier_invite(p_invite_id uuid)
returns uuid
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_email text;
    v_connection_id uuid;
begin
    if v_user_id is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;

    select lower(btrim(u.email))
      into v_email
      from auth.users u
     where u.id = v_user_id
       and u.email_confirmed_at is not null;

    if v_email is null or v_email = '' then
        raise exception 'A verified Google account email is required'
            using errcode = '42501';
    end if;

    update public.supplier_connections c
       set supplier_user_id = v_user_id,
           status = 'accepted',
           accepted_at = coalesce(c.accepted_at, now()),
           updated_at = now()
     where c.id = p_invite_id
       and c.supplier_email_normalized = v_email
       and c.status = 'pending'
       and (c.supplier_user_id is null or c.supplier_user_id = v_user_id)
    returning c.id into v_connection_id;

    if v_connection_id is null then
        select c.id into v_connection_id
          from public.supplier_connections c
         where c.id = p_invite_id
           and c.supplier_email_normalized = v_email
           and c.supplier_user_id = v_user_id
           and c.status = 'accepted';
    end if;

    if v_connection_id is null then
        raise exception 'No pending supplier invitation found for this Google account'
            using errcode = '42501';
    end if;

    return v_connection_id;
end;
$$;

create or replace function public.reject_my_supplier_invite(p_invite_id uuid)
returns uuid
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_email text;
    v_connection_id uuid;
begin
    if v_user_id is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;

    select lower(btrim(u.email))
      into v_email
      from auth.users u
     where u.id = v_user_id
       and u.email_confirmed_at is not null;

    update public.supplier_connections c
       set status = 'rejected',
           updated_at = now()
     where c.id = p_invite_id
       and c.supplier_email_normalized = v_email
       and c.status = 'pending'
       and (c.supplier_user_id is null or c.supplier_user_id = v_user_id)
    returning c.id into v_connection_id;

    if v_connection_id is null then
        raise exception 'No pending supplier invitation found for this Google account'
            using errcode = '42501';
    end if;

    return v_connection_id;
end;
$$;

create or replace function public.get_my_supplier_connections()
returns table (
    connection_id uuid,
    other_user_id uuid,
    other_name text,
    other_email text,
    relationship text,
    created_at timestamptz
)
language sql
security definer
set search_path = public, pg_temp
as $$
    select
        c.id,
        other_user.id,
        coalesce(
            nullif(btrim(other_user.raw_user_meta_data ->> 'full_name'), ''),
            nullif(btrim(other_user.raw_user_meta_data ->> 'name'), ''),
            case when c.buyer_user_id = auth.uid()
                 then c.supplier_name
                 else coalesce(other_user.email, 'Ledger buyer') end,
            other_user.email,
            'Supplier'
        )::text,
        coalesce(other_user.email, c.supplier_email, '')::text,
        case when c.buyer_user_id = auth.uid() then 'buyer' else 'supplier' end::text,
        c.created_at
    from public.supplier_connections c
    join auth.users other_user
      on other_user.id = case
          when c.buyer_user_id = auth.uid() then c.supplier_user_id
          else c.buyer_user_id
      end
    where c.status = 'accepted'
      and (c.buyer_user_id = auth.uid() or c.supplier_user_id = auth.uid())
    order by c.updated_at desc;
$$;

create or replace function public.send_supplier_purchase_order(
    p_connection_id uuid,
    p_sender_name text,
    p_note text,
    p_items jsonb
)
returns uuid
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_connection public.supplier_connections%rowtype;
    v_order_id uuid;
    v_item jsonb;
    v_count integer := 0;
    v_name text;
    v_unit text;
    v_quantity numeric(14,3);
begin
    if v_user_id is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;
    if jsonb_typeof(p_items) <> 'array' then
        raise exception 'Purchase order items are required' using errcode = '22023';
    end if;
    if length(coalesce(p_note, '')) > 3000 then
        raise exception 'Order note is too long' using errcode = '22023';
    end if;

    select c.*
      into v_connection
      from public.supplier_connections c
     where c.id = p_connection_id
       and c.buyer_user_id = v_user_id
       and c.status = 'accepted'
       and c.supplier_user_id is not null
     for share;

    if not found then
        raise exception 'Select an accepted supplier connection'
            using errcode = '42501';
    end if;

    select count(*) into v_count from jsonb_array_elements(p_items);
    if v_count < 1 or v_count > 100 then
        raise exception 'A purchase order must contain between 1 and 100 items'
            using errcode = '22023';
    end if;

    insert into public.supplier_purchase_orders (
        connection_id,
        buyer_user_id,
        supplier_user_id,
        sender_name,
        supplier_name,
        supplier_email,
        note,
        status
    )
    values (
        v_connection.id,
        v_user_id,
        v_connection.supplier_user_id,
        coalesce(nullif(btrim(p_sender_name), ''), 'Ledger user'),
        v_connection.supplier_name,
        v_connection.supplier_email,
        coalesce(p_note, ''),
        'sent'
    )
    returning id into v_order_id;

    for v_item in select value from jsonb_array_elements(p_items)
    loop
        v_name := btrim(coalesce(v_item ->> 'name', ''));
        v_unit := btrim(coalesce(v_item ->> 'unit', ''));
        begin
            v_quantity := (v_item ->> 'quantity')::numeric(14,3);
        exception when others then
            raise exception 'Invalid quantity in purchase order item'
                using errcode = '22023';
        end;

        if v_name = '' or v_unit = '' or v_quantity is null or v_quantity <= 0 then
            raise exception 'Each item needs a name, unit and positive quantity'
                using errcode = '22023';
        end if;

        insert into public.supplier_purchase_order_items (
            order_id,
            item_name,
            description,
            unit,
            requested_quantity,
            supplier_quantity,
            approved_quantity
        )
        values (
            v_order_id,
            v_name,
            coalesce(v_item ->> 'description', ''),
            v_unit,
            v_quantity,
            v_quantity,
            0
        );
    end loop;

    return v_order_id;
end;
$$;

create or replace function public.get_my_supplier_orders()
returns table (
    order_id uuid,
    connection_id uuid,
    buyer_user_id uuid,
    supplier_user_id uuid,
    sender_name text,
    supplier_name text,
    supplier_email text,
    buyer_email text,
    note text,
    status text,
    viewer_role text,
    created_at timestamptz,
    updated_at timestamptz
)
language sql
security definer
set search_path = public, pg_temp
as $$
    select
        o.id,
        o.connection_id,
        o.buyer_user_id,
        o.supplier_user_id,
        o.sender_name,
        o.supplier_name,
        o.supplier_email,
        coalesce(buyer.email, '')::text,
        o.note,
        o.status,
        case when o.buyer_user_id = auth.uid() then 'buyer' else 'supplier' end::text,
        o.created_at,
        o.updated_at
    from public.supplier_purchase_orders o
    join auth.users buyer on buyer.id = o.buyer_user_id
    where o.buyer_user_id = auth.uid()
       or o.supplier_user_id = auth.uid()
    order by o.created_at desc;
$$;

create or replace function public.get_supplier_purchase_order_items(p_order_id uuid)
returns table (
    line_id uuid,
    item_name text,
    description text,
    unit text,
    requested_quantity numeric,
    supplier_quantity numeric,
    approved_quantity numeric
)
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
    if auth.uid() is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;
    if not exists (
        select 1
          from public.supplier_purchase_orders o
         where o.id = p_order_id
           and (o.buyer_user_id = auth.uid() or o.supplier_user_id = auth.uid())
    ) then
        raise exception 'Purchase order not found or access denied'
            using errcode = '42501';
    end if;

    return query
    select i.id, i.item_name, i.description, i.unit,
           i.requested_quantity, i.supplier_quantity, i.approved_quantity
      from public.supplier_purchase_order_items i
     where i.order_id = p_order_id
     order by i.created_at, i.id;
end;
$$;

create or replace function public.respond_supplier_purchase_order(
    p_order_id uuid,
    p_action text,
    p_items jsonb default '[]'::jsonb
)
returns text
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_order public.supplier_purchase_orders%rowtype;
    v_line record;
    v_item jsonb;
    v_line_id uuid;
    v_quantity numeric(14,3);
    v_item_count integer;
    v_order_item_count integer;
    v_distinct_count integer;
    v_positive_count integer;
begin
    if auth.uid() is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;

    select o.* into v_order
      from public.supplier_purchase_orders o
     where o.id = p_order_id
     for update;

    if not found or v_order.supplier_user_id <> auth.uid() then
        raise exception 'Purchase order not found or access denied'
            using errcode = '42501';
    end if;
    if v_order.status <> 'sent' then
        raise exception 'This purchase order is no longer awaiting supplier response'
            using errcode = '55000';
    end if;

    if p_action = 'accept' then
        update public.supplier_purchase_order_items
           set supplier_quantity = requested_quantity,
               approved_quantity = requested_quantity
         where order_id = p_order_id;
        update public.supplier_purchase_orders
           set status = 'pending_delivery',
               responded_at = now(),
               updated_at = now()
         where id = p_order_id;
    elsif p_action = 'reject' then
        update public.supplier_purchase_orders
           set status = 'rejected',
               responded_at = now(),
               updated_at = now()
         where id = p_order_id;
    elsif p_action = 'partial' then
        if jsonb_typeof(p_items) <> 'array' then
            raise exception 'Revised quantities are required' using errcode = '22023';
        end if;

        select count(*) into v_item_count from jsonb_array_elements(p_items);
        select count(*) into v_order_item_count
          from public.supplier_purchase_order_items i
         where i.order_id = p_order_id;

        select count(distinct x.value ->> 'line_id')
          into v_distinct_count
          from jsonb_array_elements(p_items) x;

        if v_item_count <> v_order_item_count
           or v_distinct_count <> v_order_item_count then
            raise exception 'Submit one revised quantity for every order item'
                using errcode = '22023';
        end if;

        for v_item in select value from jsonb_array_elements(p_items)
        loop
            begin
                v_line_id := (v_item ->> 'line_id')::uuid;
                v_quantity := (v_item ->> 'quantity')::numeric(14,3);
            exception when others then
                raise exception 'Invalid revised order quantity'
                    using errcode = '22023';
            end;

            select i.* into v_line
              from public.supplier_purchase_order_items i
             where i.id = v_line_id
               and i.order_id = p_order_id;

            if not found then
                raise exception 'An order item does not belong to this purchase order'
                    using errcode = '42501';
            end if;

            if v_quantity is null
               or v_quantity < 0
               or v_quantity > v_line.requested_quantity then
                raise exception 'Supplier can only reduce an item quantity, not increase it'
                    using errcode = '22023';
            end if;
        end loop;

        select count(*) into v_positive_count
          from jsonb_array_elements(p_items) x
         where coalesce((x.value ->> 'quantity')::numeric, 0) > 0;

        if v_positive_count = 0 then
            raise exception 'At least one item quantity must remain above zero'
                using errcode = '22023';
        end if;

        update public.supplier_purchase_order_items i
           set supplier_quantity = (x.value ->> 'quantity')::numeric(14,3)
          from jsonb_array_elements(p_items) x
         where i.order_id = p_order_id
           and i.id = (x.value ->> 'line_id')::uuid;

        update public.supplier_purchase_orders
           set status = 'awaiting_sender_approval',
               responded_at = now(),
               updated_at = now()
         where id = p_order_id;
    else
        raise exception 'Unsupported supplier response'
            using errcode = '22023';
    end if;

    return p_action;
end;
$$;

create or replace function public.approve_supplier_purchase_order_revision(
    p_order_id uuid,
    p_approve boolean
)
returns text
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_order public.supplier_purchase_orders%rowtype;
begin
    if auth.uid() is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;

    select o.* into v_order
      from public.supplier_purchase_orders o
     where o.id = p_order_id
     for update;

    if not found or v_order.buyer_user_id <> auth.uid() then
        raise exception 'Purchase order not found or access denied'
            using errcode = '42501';
    end if;
    if v_order.status <> 'awaiting_sender_approval' then
        raise exception 'This purchase order is not awaiting sender approval'
            using errcode = '55000';
    end if;

    if p_approve then
        update public.supplier_purchase_order_items
           set approved_quantity = supplier_quantity
         where order_id = p_order_id;
        update public.supplier_purchase_orders
           set status = 'pending_delivery',
               updated_at = now()
         where id = p_order_id;
        return 'approved';
    else
        update public.supplier_purchase_orders
           set status = 'rejected',
               updated_at = now()
         where id = p_order_id;
        return 'rejected';
    end if;
end;
$$;

create or replace function public.mark_supplier_purchase_order(
    p_order_id uuid,
    p_status text
)
returns text
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_order public.supplier_purchase_orders%rowtype;
begin
    if auth.uid() is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;
    if p_status is null or p_status not in ('delivered', 'cancelled') then
        raise exception 'Only Delivered or Cancelled status is allowed'
            using errcode = '22023';
    end if;

    select o.* into v_order
      from public.supplier_purchase_orders o
     where o.id = p_order_id
     for update;

    if not found or v_order.supplier_user_id <> auth.uid() then
        raise exception 'Purchase order not found or access denied'
            using errcode = '42501';
    end if;
    if v_order.status <> 'pending_delivery' then
        raise exception 'Only approved pending orders can be completed'
            using errcode = '55000';
    end if;

    update public.supplier_purchase_orders
       set status = p_status,
           completed_at = now(),
           updated_at = now()
     where id = p_order_id;

    return p_status;
end;
$$;

revoke all on function public.create_supplier_invite(text, text)
    from public, anon, authenticated;
revoke all on function public.get_my_supplier_invites()
    from public, anon, authenticated;
revoke all on function public.accept_my_supplier_invite(uuid)
    from public, anon, authenticated;
revoke all on function public.reject_my_supplier_invite(uuid)
    from public, anon, authenticated;
revoke all on function public.get_my_supplier_connections()
    from public, anon, authenticated;
revoke all on function public.send_supplier_purchase_order(uuid, text, text, jsonb)
    from public, anon, authenticated;
revoke all on function public.get_my_supplier_orders()
    from public, anon, authenticated;
revoke all on function public.get_supplier_purchase_order_items(uuid)
    from public, anon, authenticated;
revoke all on function public.respond_supplier_purchase_order(uuid, text, jsonb)
    from public, anon, authenticated;
revoke all on function public.approve_supplier_purchase_order_revision(uuid, boolean)
    from public, anon, authenticated;
revoke all on function public.mark_supplier_purchase_order(uuid, text)
    from public, anon, authenticated;

grant execute on function public.create_supplier_invite(text, text) to authenticated;
grant execute on function public.get_my_supplier_invites() to authenticated;
grant execute on function public.accept_my_supplier_invite(uuid) to authenticated;
grant execute on function public.reject_my_supplier_invite(uuid) to authenticated;
grant execute on function public.get_my_supplier_connections() to authenticated;
grant execute on function public.send_supplier_purchase_order(uuid, text, text, jsonb) to authenticated;
grant execute on function public.get_my_supplier_orders() to authenticated;
grant execute on function public.get_supplier_purchase_order_items(uuid) to authenticated;
grant execute on function public.respond_supplier_purchase_order(uuid, text, jsonb) to authenticated;
grant execute on function public.approve_supplier_purchase_order_revision(uuid, boolean) to authenticated;
grant execute on function public.mark_supplier_purchase_order(uuid, text) to authenticated;

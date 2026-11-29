-- Per-user display labels and permanent connection deletion.
-- A connection rename is private to the account making the change.
-- Deletion removes every order and its item rows for BOTH participants.

alter table public.supplier_connections
    add column if not exists buyer_display_name text,
    add column if not exists supplier_display_name text;

update public.supplier_connections
   set supplier_display_name = coalesce(nullif(btrim(supplier_display_name), ''), supplier_name)
 where supplier_display_name is null or btrim(supplier_display_name) = '';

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
        case
            when c.buyer_user_id = auth.uid() then
                coalesce(nullif(btrim(c.supplier_display_name), ''), nullif(btrim(c.supplier_name), ''), other_user.email, 'Supplier')
            else
                coalesce(nullif(btrim(c.buyer_display_name), ''),
                    nullif(btrim(other_user.raw_user_meta_data ->> 'full_name'), ''),
                    nullif(btrim(other_user.raw_user_meta_data ->> 'name'), ''),
                    other_user.email, 'Ledger buyer')
        end::text,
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

create or replace function public.rename_my_supplier_connection(
    p_connection_id uuid,
    p_name text
)
returns text
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_connection public.supplier_connections%rowtype;
    v_name text := btrim(coalesce(p_name, ''));
begin
    if v_user_id is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;
    if v_name = '' or length(v_name) > 100 then
        raise exception 'Name must contain 1 to 100 characters' using errcode = '22023';
    end if;

    select * into v_connection
      from public.supplier_connections
     where id = p_connection_id
       and status = 'accepted'
       and (buyer_user_id = v_user_id or supplier_user_id = v_user_id)
     for update;

    if not found then
        raise exception 'Connected supplier or buyer not found' using errcode = 'P0002';
    end if;

    if v_connection.buyer_user_id = v_user_id then
        update public.supplier_connections
           set supplier_display_name = v_name, updated_at = now()
         where id = p_connection_id;
    else
        update public.supplier_connections
           set buyer_display_name = v_name, updated_at = now()
         where id = p_connection_id;
    end if;

    return v_name;
end;
$$;

create or replace function public.delete_my_supplier_connection(p_connection_id uuid)
returns text
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_connection public.supplier_connections%rowtype;
begin
    if v_user_id is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;

    select * into v_connection
      from public.supplier_connections
     where id = p_connection_id
       and status = 'accepted'
       and (buyer_user_id = v_user_id or supplier_user_id = v_user_id)
     for update;

    if not found then
        raise exception 'Connected supplier or buyer not found' using errcode = 'P0002';
    end if;

    -- The order -> connection FK is ON DELETE RESTRICT, so remove orders first.
    -- Their line items are removed by the existing ON DELETE CASCADE FK.
    delete from public.supplier_purchase_orders
     where connection_id = p_connection_id;

    delete from public.supplier_connections
     where id = p_connection_id;

    return 'deleted';
end;
$$;

revoke all on function public.rename_my_supplier_connection(uuid, text) from public, anon;
revoke all on function public.delete_my_supplier_connection(uuid) from public, anon;
grant execute on function public.rename_my_supplier_connection(uuid, text) to authenticated;
grant execute on function public.delete_my_supplier_connection(uuid) to authenticated;

-- Keep the existing connection-list RPC callable only by authenticated users.
revoke all on function public.get_my_supplier_connections() from public, anon;
grant execute on function public.get_my_supplier_connections() to authenticated;

-- Require a genuine quantity reduction for supplier partial approvals.
-- Also keeps the revision write atomic with the order status transition.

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
    v_reduced_count integer := 0;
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

            if v_quantity < v_line.requested_quantity then
                v_reduced_count := v_reduced_count + 1;
            end if;
        end loop;

        if v_reduced_count = 0 then
            raise exception 'Reduce at least one item quantity before requesting sender approval'
                using errcode = '22023';
        end if;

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

grant execute on function public.respond_supplier_purchase_order(uuid, text, jsonb)
    to authenticated;

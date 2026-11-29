-- Supplier connection and Purchase Order push notifications.
-- Uses the existing user_fcm_tokens table and FCM worker infrastructure.
-- Notifications are inserted transactionally with the supplier state change.

create table if not exists public.supplier_notification_outbox (
    id uuid primary key default gen_random_uuid(),
    recipient_user_id uuid not null references auth.users(id) on delete cascade,
    title text not null,
    body text not null,
    data jsonb not null default '{}'::jsonb
        check (jsonb_typeof(data) = 'object'),
    status text not null default 'pending'
        check (status in ('pending', 'processing', 'sent', 'failed')),
    attempts integer not null default 0 check (attempts >= 0),
    last_error text,
    created_at timestamptz not null default now(),
    locked_at timestamptz,
    processed_at timestamptz
);

create index if not exists supplier_notification_outbox_pending_idx
    on public.supplier_notification_outbox(created_at)
    where status in ('pending', 'processing');

alter table public.supplier_notification_outbox enable row level security;
revoke all on table public.supplier_notification_outbox from public, anon, authenticated;
grant all on table public.supplier_notification_outbox to service_role;

create or replace function public.enqueue_supplier_notification(
    p_recipient_user_id uuid,
    p_type text,
    p_title text,
    p_body text,
    p_connection_id uuid default null,
    p_order_id uuid default null
)
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
    if p_recipient_user_id is null then
        return;
    end if;

    insert into public.supplier_notification_outbox (
        recipient_user_id,
        title,
        body,
        data
    )
    values (
        p_recipient_user_id,
        p_title,
        p_body,
        jsonb_strip_nulls(jsonb_build_object(
            'type', p_type,
            'connection_id', p_connection_id,
            'order_id', p_order_id
        ))
    );
end;
$$;

revoke all on function public.enqueue_supplier_notification(uuid, text, text, text, uuid, uuid)
    from public, anon, authenticated;

create or replace function public.notify_supplier_connection_change()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_recipient uuid;
    v_buyer_name text;
begin
    if tg_op = 'INSERT' then
        if new.status = 'pending' then
            v_recipient := new.supplier_user_id;

            if v_recipient is null then
                select u.id
                  into v_recipient
                  from auth.users u
                 where lower(btrim(u.email)) = new.supplier_email_normalized
                   and u.email_confirmed_at is not null
                 order by u.created_at
                 limit 1;
            end if;

            select coalesce(
                nullif(btrim(u.raw_user_meta_data ->> 'full_name'), ''),
                nullif(btrim(u.raw_user_meta_data ->> 'name'), ''),
                u.email,
                'Ledger user'
            )
              into v_buyer_name
              from auth.users u
             where u.id = new.buyer_user_id;

            perform public.enqueue_supplier_notification(
                v_recipient,
                'supplier_invite_received',
                'Supplier connection request',
                coalesce(v_buyer_name, 'A Ledger user') || ' wants to connect with you as a supplier.',
                new.id,
                null
            );
        end if;

        return new;
    end if;

    if old.status is distinct from new.status then
        if old.status = 'pending' and new.status = 'accepted' then
            perform public.enqueue_supplier_notification(
                new.buyer_user_id,
                'supplier_invite_accepted',
                'Supplier request accepted',
                coalesce(new.supplier_name, 'Your supplier') || ' accepted your connection request.',
                new.id,
                null
            );

        elsif old.status = 'pending' and new.status = 'rejected' then
            if auth.uid() = new.buyer_user_id then
                -- Buyer cancelled the outgoing request.
                perform public.enqueue_supplier_notification(
                    new.supplier_user_id,
                    'supplier_invite_cancelled',
                    'Supplier request cancelled',
                    'The supplier connection request was cancelled by the buyer.',
                    new.id,
                    null
                );
            else
                -- Supplier rejected the request.
                perform public.enqueue_supplier_notification(
                    new.buyer_user_id,
                    'supplier_invite_rejected',
                    'Supplier request rejected',
                    coalesce(new.supplier_name, 'The supplier') || ' rejected your connection request.',
                    new.id,
                    null
                );
            end if;

        elsif old.status <> 'pending' and new.status = 'pending' then
            -- A previously rejected/cancelled request has been sent again.
            v_recipient := new.supplier_user_id;
            if v_recipient is null then
                select u.id into v_recipient
                  from auth.users u
                 where lower(btrim(u.email)) = new.supplier_email_normalized
                   and u.email_confirmed_at is not null
                 order by u.created_at
                 limit 1;
            end if;

            select coalesce(
                nullif(btrim(u.raw_user_meta_data ->> 'full_name'), ''),
                nullif(btrim(u.raw_user_meta_data ->> 'name'), ''),
                u.email,
                'Ledger user'
            )
              into v_buyer_name
              from auth.users u
             where u.id = new.buyer_user_id;

            perform public.enqueue_supplier_notification(
                v_recipient,
                'supplier_invite_received',
                'Supplier connection request',
                coalesce(v_buyer_name, 'A Ledger user') || ' sent you a supplier connection request.',
                new.id,
                null
            );
        end if;
    end if;

    return new;
end;
$$;

drop trigger if exists trg_notify_supplier_connection_change
    on public.supplier_connections;

create trigger trg_notify_supplier_connection_change
after insert or update of status on public.supplier_connections
for each row
execute function public.notify_supplier_connection_change();

create or replace function public.notify_supplier_purchase_order_change()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
    if tg_op = 'INSERT' then
        if new.status = 'sent' then
            perform public.enqueue_supplier_notification(
                new.supplier_user_id,
                'supplier_order_received',
                'New purchase order',
                coalesce(new.sender_name, 'A buyer') || ' sent you a purchase order.',
                new.connection_id,
                new.id
            );
        end if;

        return new;
    end if;

    if old.status is distinct from new.status then
        if old.status = 'sent' and new.status = 'pending_delivery' then
            perform public.enqueue_supplier_notification(
                new.buyer_user_id,
                'supplier_order_accepted',
                'Purchase order accepted',
                coalesce(new.supplier_name, 'Your supplier') || ' accepted your purchase order.',
                new.connection_id,
                new.id
            );

        elsif old.status = 'sent' and new.status = 'rejected' then
            perform public.enqueue_supplier_notification(
                new.buyer_user_id,
                'supplier_order_rejected',
                'Purchase order rejected',
                coalesce(new.supplier_name, 'Your supplier') || ' rejected your purchase order.',
                new.connection_id,
                new.id
            );

        elsif old.status = 'sent' and new.status = 'awaiting_sender_approval' then
            perform public.enqueue_supplier_notification(
                new.buyer_user_id,
                'supplier_order_partial',
                'Partial acceptance needs approval',
                coalesce(new.supplier_name, 'Your supplier') || ' proposed reduced quantities. Review the revised order.',
                new.connection_id,
                new.id
            );

        elsif old.status = 'awaiting_sender_approval' and new.status = 'pending_delivery' then
            perform public.enqueue_supplier_notification(
                new.supplier_user_id,
                'supplier_order_revision_approved',
                'Revised order approved',
                coalesce(new.sender_name, 'The buyer') || ' approved your revised quantities. The order is pending delivery.',
                new.connection_id,
                new.id
            );

        elsif old.status = 'awaiting_sender_approval' and new.status = 'rejected' then
            perform public.enqueue_supplier_notification(
                new.supplier_user_id,
                'supplier_order_revision_rejected',
                'Revised order rejected',
                coalesce(new.sender_name, 'The buyer') || ' rejected your proposed revised quantities.',
                new.connection_id,
                new.id
            );

        elsif old.status = 'pending_delivery' and new.status = 'delivered' then
            perform public.enqueue_supplier_notification(
                new.buyer_user_id,
                'supplier_order_delivered',
                'Order marked delivered',
                coalesce(new.supplier_name, 'Your supplier') || ' marked the purchase order as delivered.',
                new.connection_id,
                new.id
            );

        elsif old.status = 'pending_delivery' and new.status = 'cancelled' then
            perform public.enqueue_supplier_notification(
                new.buyer_user_id,
                'supplier_order_cancelled',
                'Order cancelled',
                coalesce(new.supplier_name, 'Your supplier') || ' cancelled the purchase order.',
                new.connection_id,
                new.id
            );
        end if;
    end if;

    return new;
end;
$$;

drop trigger if exists trg_notify_supplier_purchase_order_change
    on public.supplier_purchase_orders;

create trigger trg_notify_supplier_purchase_order_change
after insert or update of status on public.supplier_purchase_orders
for each row
execute function public.notify_supplier_purchase_order_change();

-- The worker runs with the Supabase service-role key. Claim rows atomically
-- so overlapping scheduled invocations cannot send the same notification.
create or replace function public.claim_supplier_notifications(
    p_batch_size integer default 50
)
returns table (
    id uuid,
    recipient_user_id uuid,
    title text,
    body text,
    data jsonb,
    attempts integer
)
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
    return query
    with picked as (
        select n.id
          from public.supplier_notification_outbox n
         where n.status = 'pending'
            or (
                n.status = 'processing'
                and n.locked_at < now() - interval '10 minutes'
            )
         order by n.created_at
         for update skip locked
         limit greatest(1, least(coalesce(p_batch_size, 50), 100))
    )
    update public.supplier_notification_outbox n
       set status = 'processing',
           attempts = n.attempts + 1,
           locked_at = now(),
           last_error = null
      from picked
     where n.id = picked.id
    returning n.id, n.recipient_user_id, n.title, n.body, n.data, n.attempts;
end;
$$;

revoke all on function public.claim_supplier_notifications(integer)
    from public, anon, authenticated;
grant execute on function public.claim_supplier_notifications(integer)
    to service_role;

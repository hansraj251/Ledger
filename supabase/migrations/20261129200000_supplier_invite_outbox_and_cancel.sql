-- Supplier invitation outbox and buyer-side cancellation.
-- Cancelled requests are stored as rejected so the existing unique buyer/email
-- record can be safely re-used by create_supplier_invite for a later invitation.

create or replace function public.get_my_outgoing_supplier_invites()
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
begin
    if v_user_id is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;

    return query
    select
        c.id,
        coalesce(
            nullif(btrim(u.raw_user_meta_data ->> 'full_name'), ''),
            nullif(btrim(u.raw_user_meta_data ->> 'name'), ''),
            u.email,
            'Ledger user'
        )::text,
        coalesce(u.email, '')::text,
        c.supplier_name,
        c.supplier_email,
        c.created_at
    from public.supplier_connections c
    join auth.users u on u.id = c.buyer_user_id
    where c.buyer_user_id = v_user_id
      and c.status = 'pending'
    order by c.created_at desc;
end;
$$;

create or replace function public.cancel_my_supplier_invite(p_invite_id uuid)
returns uuid
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_connection_id uuid;
begin
    if v_user_id is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;

    update public.supplier_connections c
       set status = 'rejected',
           updated_at = now()
     where c.id = p_invite_id
       and c.buyer_user_id = v_user_id
       and c.status = 'pending'
    returning c.id into v_connection_id;

    if v_connection_id is null then
        raise exception 'No pending supplier request found to cancel'
            using errcode = 'P0002';
    end if;

    return v_connection_id;
end;
$$;

revoke all on function public.get_my_outgoing_supplier_invites() from public, anon;
revoke all on function public.cancel_my_supplier_invite(uuid) from public, anon;
grant execute on function public.get_my_outgoing_supplier_invites() to authenticated;
grant execute on function public.cancel_my_supplier_invite(uuid) to authenticated;

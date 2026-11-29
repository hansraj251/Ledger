begin;

-- Align Ledger Online Groups. Separate from Room/Offline Groups.

create table if not exists public.cloud_groups (
    id uuid primary key default gen_random_uuid(),
    name text not null check (length(trim(name)) between 1 and 120),
    owner_id uuid not null references auth.users(id) on delete restrict,
    created_at timestamptz not null default now()
);

create table if not exists public.cloud_group_members (
    id uuid primary key default gen_random_uuid(),
    group_id uuid not null references public.cloud_groups(id) on delete cascade,
    -- RESTRICT is intentional: SET NULL would violate the pending/joined check below.
    user_id uuid references auth.users(id) on delete restrict,
    member_name text not null check (length(trim(member_name)) between 1 and 120),
    member_email text not null check (member_email = lower(trim(member_email))),
    role text not null default 'member' check (role in ('owner', 'member')),
    status text not null default 'pending' check (status in ('pending', 'joined')),
    added_by uuid not null references auth.users(id) on delete restrict,
    joined_at timestamptz,
    created_at timestamptz not null default now(),
    check (
        (status = 'pending' and user_id is null and joined_at is null)
        or
        (status = 'joined' and user_id is not null and joined_at is not null)
    ),
    unique (id, group_id),
    unique (group_id, member_email)
);

create unique index if not exists cloud_group_members_one_user_per_group
    on public.cloud_group_members(group_id, user_id) where user_id is not null;
create index if not exists cloud_group_members_user_status_idx
    on public.cloud_group_members(user_id, status);

create table if not exists public.cloud_group_expenses (
    id uuid primary key default gen_random_uuid(),
    group_id uuid not null references public.cloud_groups(id) on delete cascade,
    title text not null check (length(trim(title)) between 1 and 160),
    amount numeric(14,2) not null check (amount > 0),
    category text not null default '',
    note text not null default '',
    expense_date_ms bigint not null,
    split_mode text not null,
    created_by uuid not null references auth.users(id) on delete restrict,
    created_at_ms bigint not null,
    updated_at timestamptz not null default now(),
    unique (id, group_id)
);
create index if not exists cloud_group_expenses_group_date_idx
    on public.cloud_group_expenses(group_id, expense_date_ms desc);

create table if not exists public.cloud_group_expense_splits (
    id uuid primary key default gen_random_uuid(),
    group_id uuid not null,
    expense_id uuid not null,
    member_id uuid not null,
    member_name_snapshot text not null,
    amount numeric(14,2) not null check (amount >= 0),
    share_units numeric(14,4) not null default 1 check (share_units >= 0),
    foreign key (expense_id, group_id)
        references public.cloud_group_expenses(id, group_id) on delete cascade,
    foreign key (member_id, group_id)
        references public.cloud_group_members(id, group_id) on delete restrict,
    unique (expense_id, member_id)
);
create index if not exists cloud_group_expense_splits_group_idx
    on public.cloud_group_expense_splits(group_id);

create table if not exists public.cloud_group_expense_payments (
    id uuid primary key default gen_random_uuid(),
    group_id uuid not null,
    expense_id uuid not null,
    member_id uuid not null,
    member_name_snapshot text not null,
    amount numeric(14,2) not null check (amount > 0),
    paid_at_ms bigint not null,
    foreign key (expense_id, group_id)
        references public.cloud_group_expenses(id, group_id) on delete cascade,
    foreign key (member_id, group_id)
        references public.cloud_group_members(id, group_id) on delete restrict
);
create index if not exists cloud_group_expense_payments_expense_idx
    on public.cloud_group_expense_payments(expense_id);

create table if not exists public.cloud_group_settlements (
    id uuid primary key default gen_random_uuid(),
    group_id uuid not null references public.cloud_groups(id) on delete cascade,
    member_id uuid not null,
    member_name_snapshot text not null,
    amount numeric(14,2) not null check (amount > 0),
    received_at_ms bigint not null,
    payment_type text not null default 'Cash',
    foreign key (member_id, group_id)
        references public.cloud_group_members(id, group_id) on delete restrict
);
create index if not exists cloud_group_settlements_group_date_idx
    on public.cloud_group_settlements(group_id, received_at_ms desc);

create or replace function public.is_cloud_group_member(p_group_id uuid)
returns boolean
language sql stable security definer set search_path = ''
as $$
    select exists (
        select 1 from public.cloud_group_members m
        where m.group_id = p_group_id
          and m.user_id = (select auth.uid())
          and m.status = 'joined'
    );
$$;

create or replace function public.is_cloud_group_owner(p_group_id uuid)
returns boolean
language sql stable security definer set search_path = ''
as $$
    select exists (
        select 1 from public.cloud_groups g
        where g.id = p_group_id and g.owner_id = (select auth.uid())
    );
$$;

create or replace function public.cloud_group_add_owner_membership()
returns trigger
language plpgsql security definer set search_path = ''
as $$
declare
    v_email text;
    v_name text;
begin
    select lower(trim(u.email)),
           coalesce(nullif(trim(u.raw_user_meta_data ->> 'full_name'), ''),
                    nullif(trim(u.raw_user_meta_data ->> 'name'), ''), u.email)
      into v_email, v_name
      from auth.users u
     where u.id = new.owner_id and u.email_confirmed_at is not null;

    if v_email is null then
        raise exception 'Owner must have a verified email address.';
    end if;

    insert into public.cloud_group_members
        (group_id, user_id, member_name, member_email, role, status, added_by, joined_at)
    values
        (new.id, new.owner_id, v_name, v_email, 'owner', 'joined', new.owner_id, now());
    return new;
end;
$$;

drop trigger if exists trg_cloud_group_owner_membership on public.cloud_groups;
create trigger trg_cloud_group_owner_membership
after insert on public.cloud_groups
for each row execute function public.cloud_group_add_owner_membership();

create or replace function public.add_cloud_group_member(
    p_group_id uuid,
    p_member_name text,
    p_member_email text
)
returns table(member_id uuid, member_status text, linked_user_id uuid)
language plpgsql security definer set search_path = ''
as $$
declare
    v_actor uuid := (select auth.uid());
    v_email text := lower(trim(p_member_email));
    v_name text := trim(p_member_name);
    v_target_user uuid;
    v_row public.cloud_group_members%rowtype;
begin
    if v_actor is null then raise exception 'Authentication required.'; end if;
    if not public.is_cloud_group_member(p_group_id) then
        raise exception 'Only a joined group member can add another member.';
    end if;
    if v_name is null or length(v_name) = 0 or length(v_name) > 120 then
        raise exception 'Enter a valid member name (1-120 characters).';
    end if;
    if v_email is null or v_email !~* '^[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}$' then
        raise exception 'Enter a valid email address.';
    end if;

    select u.id into v_target_user
      from auth.users u
     where lower(u.email) = v_email and u.email_confirmed_at is not null
     limit 1;

    if v_target_user is not null and exists (
        select 1 from public.cloud_group_members m
         where m.group_id = p_group_id
           and m.user_id = v_target_user
           and m.member_email <> v_email
    ) then
        raise exception 'This account is already a member of the group.';
    end if;

    insert into public.cloud_group_members
        (group_id, user_id, member_name, member_email, role, status, added_by, joined_at)
    values
        (p_group_id, v_target_user, v_name, v_email, 'member',
         case when v_target_user is null then 'pending' else 'joined' end,
         v_actor, case when v_target_user is null then null else now() end)
    on conflict (group_id, member_email) do update set
        member_name = excluded.member_name,
        user_id = coalesce(public.cloud_group_members.user_id, excluded.user_id),
        status = case
            when coalesce(public.cloud_group_members.user_id, excluded.user_id) is null then 'pending'
            else 'joined'
        end,
        joined_at = case
            when coalesce(public.cloud_group_members.user_id, excluded.user_id) is null then null
            else coalesce(public.cloud_group_members.joined_at, now())
        end
    returning * into v_row;

    return query select v_row.id, v_row.status, v_row.user_id;
end;
$$;

create or replace function public.claim_pending_cloud_group_memberships()
returns integer
language plpgsql security definer set search_path = ''
as $$
declare
    v_user uuid := (select auth.uid());
    v_email text;
    v_count integer;
begin
    if v_user is null then raise exception 'Authentication required.'; end if;

    select lower(trim(u.email)) into v_email
      from auth.users u
     where u.id = v_user and u.email_confirmed_at is not null;
    if v_email is null then raise exception 'A verified email address is required.'; end if;

    update public.cloud_group_members m
       set user_id = v_user, status = 'joined', joined_at = now()
     where m.member_email = v_email
       and m.user_id is null
       and m.status = 'pending'
       and not exists (
           select 1 from public.cloud_group_members x
            where x.group_id = m.group_id and x.user_id = v_user
       );
    get diagnostics v_count = row_count;
    return v_count;
end;
$$;

alter table public.cloud_groups enable row level security;
alter table public.cloud_group_members enable row level security;
alter table public.cloud_group_expenses enable row level security;
alter table public.cloud_group_expense_splits enable row level security;
alter table public.cloud_group_expense_payments enable row level security;
alter table public.cloud_group_settlements enable row level security;

-- Idempotent policy creation.
drop policy if exists cloud_groups_select_member on public.cloud_groups;
drop policy if exists cloud_groups_insert_owner on public.cloud_groups;
drop policy if exists cloud_groups_update_owner on public.cloud_groups;
drop policy if exists cloud_groups_delete_owner on public.cloud_groups;
create policy cloud_groups_select_member on public.cloud_groups
    for select to authenticated using (public.is_cloud_group_member(id));
create policy cloud_groups_insert_owner on public.cloud_groups
    for insert to authenticated with check (owner_id = (select auth.uid()));
create policy cloud_groups_update_owner on public.cloud_groups
    for update to authenticated using (owner_id = (select auth.uid()))
    with check (owner_id = (select auth.uid()));
create policy cloud_groups_delete_owner on public.cloud_groups
    for delete to authenticated using (owner_id = (select auth.uid()));

drop policy if exists cloud_group_members_select_member on public.cloud_group_members;
create policy cloud_group_members_select_member on public.cloud_group_members
    for select to authenticated using (public.is_cloud_group_member(group_id));

-- All joined members may manage group expense data. created_by cannot be changed on update.
drop policy if exists cloud_expenses_select_member on public.cloud_group_expenses;
drop policy if exists cloud_expenses_insert_member on public.cloud_group_expenses;
drop policy if exists cloud_expenses_update_member on public.cloud_group_expenses;
drop policy if exists cloud_expenses_delete_member on public.cloud_group_expenses;
create policy cloud_expenses_select_member on public.cloud_group_expenses
    for select to authenticated using (public.is_cloud_group_member(group_id));
create policy cloud_expenses_insert_member on public.cloud_group_expenses
    for insert to authenticated with check (
        public.is_cloud_group_member(group_id) and created_by = (select auth.uid())
    );
create policy cloud_expenses_update_member on public.cloud_group_expenses
    for update to authenticated using (public.is_cloud_group_member(group_id))
    with check (
        public.is_cloud_group_member(group_id) and created_by = (select auth.uid())
    );
create policy cloud_expenses_delete_member on public.cloud_group_expenses
    for delete to authenticated using (public.is_cloud_group_member(group_id));

drop policy if exists cloud_splits_select_member on public.cloud_group_expense_splits;
drop policy if exists cloud_splits_insert_member on public.cloud_group_expense_splits;
drop policy if exists cloud_splits_update_member on public.cloud_group_expense_splits;
drop policy if exists cloud_splits_delete_member on public.cloud_group_expense_splits;
create policy cloud_splits_select_member on public.cloud_group_expense_splits
    for select to authenticated using (public.is_cloud_group_member(group_id));
create policy cloud_splits_insert_member on public.cloud_group_expense_splits
    for insert to authenticated with check (public.is_cloud_group_member(group_id));
create policy cloud_splits_update_member on public.cloud_group_expense_splits
    for update to authenticated using (public.is_cloud_group_member(group_id))
    with check (public.is_cloud_group_member(group_id));
create policy cloud_splits_delete_member on public.cloud_group_expense_splits
    for delete to authenticated using (public.is_cloud_group_member(group_id));

drop policy if exists cloud_payments_select_member on public.cloud_group_expense_payments;
drop policy if exists cloud_payments_insert_member on public.cloud_group_expense_payments;
drop policy if exists cloud_payments_update_member on public.cloud_group_expense_payments;
drop policy if exists cloud_payments_delete_member on public.cloud_group_expense_payments;
create policy cloud_payments_select_member on public.cloud_group_expense_payments
    for select to authenticated using (public.is_cloud_group_member(group_id));
create policy cloud_payments_insert_member on public.cloud_group_expense_payments
    for insert to authenticated with check (public.is_cloud_group_member(group_id));
create policy cloud_payments_update_member on public.cloud_group_expense_payments
    for update to authenticated using (public.is_cloud_group_member(group_id))
    with check (public.is_cloud_group_member(group_id));
create policy cloud_payments_delete_member on public.cloud_group_expense_payments
    for delete to authenticated using (public.is_cloud_group_member(group_id));

drop policy if exists cloud_settlements_select_member on public.cloud_group_settlements;
drop policy if exists cloud_settlements_insert_member on public.cloud_group_settlements;
drop policy if exists cloud_settlements_update_member on public.cloud_group_settlements;
drop policy if exists cloud_settlements_delete_member on public.cloud_group_settlements;
create policy cloud_settlements_select_member on public.cloud_group_settlements
    for select to authenticated using (public.is_cloud_group_member(group_id));
create policy cloud_settlements_insert_member on public.cloud_group_settlements
    for insert to authenticated with check (public.is_cloud_group_member(group_id));
create policy cloud_settlements_update_member on public.cloud_group_settlements
    for update to authenticated using (public.is_cloud_group_member(group_id))
    with check (public.is_cloud_group_member(group_id));
create policy cloud_settlements_delete_member on public.cloud_group_settlements
    for delete to authenticated using (public.is_cloud_group_member(group_id));

-- PostgREST/Data API SQL privileges. RLS remains the row-level security boundary.
grant usage on schema public to authenticated;
grant select, insert, update, delete on public.cloud_groups to authenticated;
grant select on public.cloud_group_members to authenticated;
grant select, insert, update, delete on public.cloud_group_expenses to authenticated;
grant select, insert, update, delete on public.cloud_group_expense_splits to authenticated;
grant select, insert, update, delete on public.cloud_group_expense_payments to authenticated;
grant select, insert, update, delete on public.cloud_group_settlements to authenticated;

revoke all on function public.add_cloud_group_member(uuid, text, text) from public;
grant execute on function public.add_cloud_group_member(uuid, text, text) to authenticated;
revoke all on function public.claim_pending_cloud_group_memberships() from public;
grant execute on function public.claim_pending_cloud_group_memberships() to authenticated;
revoke all on function public.is_cloud_group_member(uuid) from public;
grant execute on function public.is_cloud_group_member(uuid) to authenticated;
revoke all on function public.is_cloud_group_owner(uuid) from public;
grant execute on function public.is_cloud_group_owner(uuid) to authenticated;

commit;

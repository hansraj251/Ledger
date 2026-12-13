-- Per-account Read favourites. RLS ensures users can only access their own rows.
begin;

create table if not exists public.read_book_favorites (
    user_id uuid not null references auth.users(id) on delete cascade,
    book_id uuid not null references public.read_books(id) on delete cascade,
    created_at timestamptz not null default now(),
    primary key (user_id, book_id)
);

create index if not exists read_book_favorites_user_created_idx
    on public.read_book_favorites (user_id, created_at desc);

alter table public.read_book_favorites enable row level security;

drop policy if exists read_book_favorites_owner_select on public.read_book_favorites;
create policy read_book_favorites_owner_select
    on public.read_book_favorites for select to authenticated
    using (user_id = auth.uid());

drop policy if exists read_book_favorites_owner_insert on public.read_book_favorites;
create policy read_book_favorites_owner_insert
    on public.read_book_favorites for insert to authenticated
    with check (user_id = auth.uid());

drop policy if exists read_book_favorites_owner_update on public.read_book_favorites;
create policy read_book_favorites_owner_update
    on public.read_book_favorites for update to authenticated
    using (user_id = auth.uid()) with check (user_id = auth.uid());

drop policy if exists read_book_favorites_owner_delete on public.read_book_favorites;
create policy read_book_favorites_owner_delete
    on public.read_book_favorites for delete to authenticated
    using (user_id = auth.uid());

grant select, insert, update, delete on public.read_book_favorites to authenticated;

commit;

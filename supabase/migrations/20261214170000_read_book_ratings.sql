-- Per-user Read ratings. Individual rating rows are not directly readable by clients.
begin;

create table if not exists public.read_book_ratings (
    user_id uuid not null references auth.users(id) on delete cascade,
    book_id uuid not null references public.read_books(id) on delete cascade,
    rating smallint not null check (rating between 1 and 5),
    updated_at timestamptz not null default now(),
    primary key (user_id, book_id)
);

create index if not exists read_book_ratings_book_idx
    on public.read_book_ratings (book_id);

alter table public.read_book_ratings enable row level security;

drop policy if exists read_book_ratings_owner_select on public.read_book_ratings;
create policy read_book_ratings_owner_select
    on public.read_book_ratings for select to authenticated
    using (user_id = auth.uid());

drop policy if exists read_book_ratings_owner_insert on public.read_book_ratings;
create policy read_book_ratings_owner_insert
    on public.read_book_ratings for insert to authenticated
    with check (user_id = auth.uid());

drop policy if exists read_book_ratings_owner_update on public.read_book_ratings;
create policy read_book_ratings_owner_update
    on public.read_book_ratings for update to authenticated
    using (user_id = auth.uid()) with check (user_id = auth.uid());

create or replace function public.read_book_ratings_set_updated_at()
returns trigger
language plpgsql
as $$
begin
    new.updated_at = now();
    return new;
end;
$$;

drop trigger if exists read_book_ratings_updated_at on public.read_book_ratings;
create trigger read_book_ratings_updated_at
before update on public.read_book_ratings
for each row execute function public.read_book_ratings_set_updated_at();

-- The view runs with its owner's table privileges but auth.uid() still identifies
-- the requesting user. It returns only aggregate values and that user's own rating.
create or replace view public.read_book_rating_summary
with (security_barrier = true, security_invoker = false)
as
select
    b.id as book_id,
    coalesce(avg(r.rating), 0)::double precision as average_rating,
    count(r.rating)::bigint as rating_count,
    (max(r.rating) filter (where r.user_id = auth.uid()))::integer as my_rating
from public.read_books b
left join public.read_book_ratings r on r.book_id = b.id
where b.status = 'published'
group by b.id;

revoke all on public.read_book_ratings from anon, authenticated;
grant select, insert, update on public.read_book_ratings to authenticated;
revoke all on public.read_book_rating_summary from anon, authenticated;
grant select on public.read_book_rating_summary to authenticated;

commit;

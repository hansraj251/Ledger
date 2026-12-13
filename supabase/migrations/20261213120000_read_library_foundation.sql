-- Align Ledger Read: library foundation.
-- Full/sample EPUB objects must remain in private Storage buckets and be served
-- only through an authenticated Edge Function after entitlement verification.

create table if not exists public.read_books (
    id uuid primary key default gen_random_uuid(),
    title text not null,
    author text not null,
    description text not null default '',
    category text not null default 'General',
    language text not null default 'en',
    cover_path text,
    full_epub_path text not null,
    sample_epub_path text not null,
    content_version integer not null default 1 check (content_version > 0),
    status text not null default 'draft' check (status in ('draft', 'published', 'unpublished')),
    display_order integer not null default 0,
    created_by uuid references auth.users(id) on delete set null,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    published_at timestamptz,
    constraint read_books_title_nonempty check (length(trim(title)) > 0),
    constraint read_books_author_nonempty check (length(trim(author)) > 0)
);

create index if not exists read_books_published_order_idx
    on public.read_books (display_order, published_at desc)
    where status = 'published';

create table if not exists public.read_book_chapters (
    id uuid primary key default gen_random_uuid(),
    book_id uuid not null references public.read_books(id) on delete cascade,
    chapter_index integer not null check (chapter_index >= 0),
    chapter_title text not null,
    is_sample boolean not null default false,
    created_at timestamptz not null default now(),
    unique (book_id, chapter_index)
);

create index if not exists read_book_chapters_book_order_idx
    on public.read_book_chapters (book_id, chapter_index);

create table if not exists public.read_progress (
    user_id uuid not null references auth.users(id) on delete cascade,
    book_id uuid not null references public.read_books(id) on delete cascade,
    locator jsonb not null default '{}'::jsonb,
    progress_percent numeric(5,2) not null default 0
        check (progress_percent >= 0 and progress_percent <= 100),
    last_read_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    primary key (user_id, book_id)
);

create index if not exists read_progress_user_recent_idx
    on public.read_progress (user_id, last_read_at desc);

create table if not exists public.read_bookmarks (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    book_id uuid not null references public.read_books(id) on delete cascade,
    locator jsonb not null,
    label text not null default '',
    created_at timestamptz not null default now()
);

create index if not exists read_bookmarks_user_book_idx
    on public.read_bookmarks (user_id, book_id, created_at desc);

create table if not exists public.read_downloads (
    user_id uuid not null references auth.users(id) on delete cascade,
    book_id uuid not null references public.read_books(id) on delete cascade,
    content_version integer not null check (content_version > 0),
    downloaded_at timestamptz not null default now(),
    last_validated_at timestamptz not null default now(),
    primary key (user_id, book_id)
);

alter table public.read_books enable row level security;
alter table public.read_book_chapters enable row level security;
alter table public.read_progress enable row level security;
alter table public.read_bookmarks enable row level security;
alter table public.read_downloads enable row level security;

-- Publicly readable metadata only for published books. EPUB paths are opaque
-- private-storage object keys; clients must not construct public object URLs.
drop policy if exists read_books_published_select on public.read_books;
create policy read_books_published_select
    on public.read_books for select
    to authenticated
    using (status = 'published');

drop policy if exists read_chapters_published_select on public.read_book_chapters;
create policy read_chapters_published_select
    on public.read_book_chapters for select
    to authenticated
    using (
        exists (
            select 1 from public.read_books b
            where b.id = book_id and b.status = 'published'
        )
    );

drop policy if exists read_progress_owner_select on public.read_progress;
create policy read_progress_owner_select on public.read_progress
    for select to authenticated using (user_id = auth.uid());
drop policy if exists read_progress_owner_insert on public.read_progress;
create policy read_progress_owner_insert on public.read_progress
    for insert to authenticated with check (user_id = auth.uid());
drop policy if exists read_progress_owner_update on public.read_progress;
create policy read_progress_owner_update on public.read_progress
    for update to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid());
drop policy if exists read_progress_owner_delete on public.read_progress;
create policy read_progress_owner_delete on public.read_progress
    for delete to authenticated using (user_id = auth.uid());

drop policy if exists read_bookmarks_owner_all on public.read_bookmarks;
create policy read_bookmarks_owner_all on public.read_bookmarks
    for all to authenticated
    using (user_id = auth.uid()) with check (user_id = auth.uid());

drop policy if exists read_downloads_owner_select on public.read_downloads;
create policy read_downloads_owner_select on public.read_downloads
    for select to authenticated using (user_id = auth.uid());
-- Download records are written only by the server-side entitlement function.

revoke all on public.read_books, public.read_book_chapters from anon, authenticated;
grant select on public.read_books, public.read_book_chapters to authenticated;
revoke all on public.read_progress, public.read_bookmarks, public.read_downloads from anon;
grant select, insert, update, delete on public.read_progress, public.read_bookmarks to authenticated;
grant select on public.read_downloads to authenticated;

-- No client insert/update/delete policies are provided for book catalogue data.
-- Admin catalogue mutations and EPUB authorization are intentionally deferred
-- to server-side functions that validate the existing admin role and Play
-- purchase entitlement; never trust a client-supplied isPremium boolean.

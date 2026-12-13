-- Align Ledger Read: safe catalogue projections.
-- Apply AFTER 20261213120000_read_library_foundation.sql.
--
-- Keep security_invoker enabled. Grant authenticated users SELECT only on the
-- columns required by the views and RLS predicates. Never grant access to
-- full_epub_path or sample_epub_path.

begin;

create or replace view public.read_book_catalogue
with (security_barrier = true, security_invoker = true)
as
select
    id,
    title,
    author,
    description,
    category,
    language,
    cover_path,
    content_version,
    display_order,
    published_at,
    created_at,
    updated_at
from public.read_books
where status = 'published';

create or replace view public.read_book_chapter_catalogue
with (security_barrier = true, security_invoker = true)
as
select
    c.id,
    c.book_id,
    c.chapter_index,
    c.chapter_title,
    c.is_sample
from public.read_book_chapters c
join public.read_books b on b.id = c.book_id
where b.status = 'published';

-- Remove table-level SELECT grants, then grant only the columns needed by the
-- views and their row-level security predicates. Storage paths stay private.
revoke select on public.read_books from anon, authenticated;
revoke select on public.read_book_chapters from anon, authenticated;

grant select (
    id, title, author, description, category, language, cover_path,
    content_version, display_order, published_at, created_at, updated_at, status
) on public.read_books to authenticated;

grant select (
    id, book_id, chapter_index, chapter_title, is_sample
) on public.read_book_chapters to authenticated;

grant select on public.read_book_catalogue to authenticated;
grant select on public.read_book_chapter_catalogue to authenticated;

commit;

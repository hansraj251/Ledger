-- Allow sample-only free books without exposing private Storage paths.
begin;

alter table public.read_books
    alter column full_epub_path drop not null;

alter table public.read_books
    add column if not exists has_full_content boolean not null default true;

update public.read_books
set has_full_content = (full_epub_path is not null and length(trim(full_epub_path)) > 0);

create or replace function public.read_books_sync_full_content_flag()
returns trigger
language plpgsql
set search_path = public
as $$
begin
    new.has_full_content := (new.full_epub_path is not null and length(trim(new.full_epub_path)) > 0);
    return new;
end;
$$;

drop trigger if exists read_books_sync_full_content_flag on public.read_books;
create trigger read_books_sync_full_content_flag
before insert or update of full_epub_path on public.read_books
for each row execute function public.read_books_sync_full_content_flag();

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
    updated_at,
    has_full_content
from public.read_books
where status = 'published';

grant select (
    id, title, author, description, category, language, cover_path,
    has_full_content, content_version, display_order, published_at, created_at, updated_at, status
) on public.read_books to authenticated;
grant select on public.read_book_catalogue to authenticated;

commit;

-- Private storage bucket for Read EPUB assets.
-- All sample/full EPUB objects remain private; Android clients must never
-- construct public object URLs or read object paths from catalogue tables.

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
    'read-books',
    'read-books',
    false,
    52428800,
    array['application/epub+zip', 'application/octet-stream']
)
on conflict (id) do update
set public = false,
    file_size_limit = excluded.file_size_limit,
    allowed_mime_types = excluded.allowed_mime_types;

-- No client storage policies are created. Only trusted Edge Functions using
-- the service-role key may create signed URLs or upload/publish EPUB files.

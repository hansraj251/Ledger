-- Allow book cover image uploads into the existing private read-books bucket.
update storage.buckets
set allowed_mime_types = array[
    'application/epub+zip',
    'application/octet-stream',
    'image/jpeg',
    'image/png',
    'image/webp'
],
file_size_limit = 52428800
where id = 'read-books';

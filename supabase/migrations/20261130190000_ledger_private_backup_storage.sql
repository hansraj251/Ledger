-- Private per-user storage for Align Ledger SQLite backup snapshots.
-- The Android client must upload to: <auth.uid()>/Ledger Backup.db
-- No Ledger business tables or Room schema are changed by this migration.

insert into storage.buckets (
    id,
    name,
    public,
    file_size_limit,
    allowed_mime_types
)
values (
    'ledger-backups',
    'ledger-backups',
    false,
    104857600,
    array['application/x-sqlite3']::text[]
)
on conflict (id) do update
set
    name = excluded.name,
    public = false,
    file_size_limit = excluded.file_size_limit,
    allowed_mime_types = excluded.allowed_mime_types;

-- A user can read only their own backup object.
drop policy if exists "ledger_backup_owner_select" on storage.objects;
create policy "ledger_backup_owner_select"
on storage.objects
for select
to authenticated
using (
    bucket_id = 'ledger-backups'
    and (storage.foldername(name))[1] = auth.uid()::text
);

-- Initial upload: INSERT.
drop policy if exists "ledger_backup_owner_insert" on storage.objects;
create policy "ledger_backup_owner_insert"
on storage.objects
for insert
to authenticated
with check (
    bucket_id = 'ledger-backups'
    and (storage.foldername(name))[1] = auth.uid()::text
);

-- Subsequent automatic backup updates: UPDATE, restricted to the same owner path.
drop policy if exists "ledger_backup_owner_update" on storage.objects;
create policy "ledger_backup_owner_update"
on storage.objects
for update
to authenticated
using (
    bucket_id = 'ledger-backups'
    and (storage.foldername(name))[1] = auth.uid()::text
)
with check (
    bucket_id = 'ledger-backups'
    and (storage.foldername(name))[1] = auth.uid()::text
);

-- Allow a user to delete only their own backup, e.g. explicit account/data reset.
drop policy if exists "ledger_backup_owner_delete" on storage.objects;
create policy "ledger_backup_owner_delete"
on storage.objects
for delete
to authenticated
using (
    bucket_id = 'ledger-backups'
    and (storage.foldername(name))[1] = auth.uid()::text
);

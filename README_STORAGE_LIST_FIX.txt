READ ADMIN STORAGE LIST FIX

This is a corrective patch for the Read Admin screen after the first Admin/Premium patch.

Files:
- android/app/src/main/java/com/ledger/app/read/ReadAdminScreen.kt
- supabase/functions/read-admin-manage/index.ts

What changed:
- Storage listing now walks nested folders under books/ and covers/ recursively.
- EPUB listing is paginated (100 objects per page) rather than relying on one large listing.
- Any .epub under books/ is shown: names containing sample or preview are classified as Sample; other EPUBs are classified as Full.
- Storage listing errors are returned instead of silently skipped.
- Admin screen visibly displays the number and paths of Storage EPUBs, not only inside dropdown menus.
- list_books has no status filter, so Draft, Published and Unpublished database records all appear in Admin.

Important behavior:
- Uploading an EPUB to Storage does NOT automatically create a read_books database record.
- After upload, tap Refresh. Select the Full and Sample EPUB paths, enter title/author, and tap Save as Draft. The book then appears in the Admin Books list.
- Public Read catalogue continues to show only Published books.
- Expected layout remains read-books/books/<book-folder>/full.epub and sample.epub; covers are under read-books/covers/.

Apply from project root:
  unzip -o ~/Desktop/AlignLedger_Read_Admin_Storage_List_Fix.zip

Then deploy only the updated function:
  supabase functions deploy read-admin-manage

No SQL migration is required for this fix. Do not run supabase db push for this patch.

Existing is_property_admin() RPC logic is unchanged.

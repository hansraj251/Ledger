ALIGN LEDGER READ ADMIN + PREMIUM ACCESS PATCH

ANDROID FILES (replace existing files)
- android/app/src/main/java/com/ledger/app/read/ReadAdminRepository.kt
- android/app/src/main/java/com/ledger/app/read/ReadAdminScreen.kt
- android/app/src/main/java/com/ledger/app/read/ReadRepository.kt
- android/app/src/main/java/com/ledger/app/read/ReadScreen.kt

SUPABASE FUNCTIONS (deploy these folders)
- supabase/functions/read-admin-manage
- supabase/functions/read-book-sample
- supabase/functions/read-book-full (new)
- supabase/functions/read-book-cover (new)

SUPABASE MIGRATION
- supabase/migrations/20261213150000_read_storage_cover_mime_types.sql

STORAGE LAYOUT
read-books/
  books/<book-slug>/full.epub
  books/<book-slug>/sample.epub
  covers/<cover-image>.jpg|png|webp

Upload the EPUB files directly in Supabase Dashboard > Storage > read-books.
The Admin screen lists only files in books/ and covers/. It recognizes EPUB filenames
containing "full" or "sample" (e.g. full.epub and sample.epub). Both EPUB files must
be uploaded before saving a book. The Sample EPUB must already be prepared as the
intended 10% preview; the server does not truncate an EPUB file automatically.

DEPLOY FROM PROJECT ROOT
supabase db push
supabase functions deploy read-admin-manage
supabase functions deploy read-book-sample
supabase functions deploy read-book-full
supabase functions deploy read-book-cover

SECURITY
- The Admin Edge Function checks property_admins.is_active for the authenticated user.
- Existing Android isAdmin() call to is_property_admin RPC is preserved unchanged.
- Full EPUB signed URLs are issued only after server-side marketplace_purchases
  verification for ledger_premium_yearly/subscription, with active, grace_period,
  or canceled status and expires_at > now().
- Sample EPUB access requires an authenticated session and a published book.
- Full and Sample object paths are not exposed by the public catalogue view.
- Deleting a book deletes its database row only; Storage files remain for manual cleanup.

VALIDATION NOTE
The supplied ZIPs did not include the complete Android project/Gradle files, so a full
Gradle build could not be run here. Review/build the patch in the full project before
installing it. Existing EpubReaderActivity.kt is unchanged.

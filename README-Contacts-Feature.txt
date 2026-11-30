ALIGN LEDGER - CHAT CONTACTS FEATURE PATCH

Files in this ZIP are relative to the Ledger project root.
Extract this ZIP into the existing ~/Desktop/Ledger folder.

Changed Android files:
- android/app/src/main/java/com/ledger/app/ui/ChatScreen.kt
- android/app/src/main/java/com/ledger/app/chat/ChatRepository.kt

New Supabase migration:
- supabase/migrations/20261201110000_chat_linked_contacts.sql

IMPORTANT - DATABASE STEP
This patch adds the RPC public.chat_get_linked_contacts(). The Contacts screen
uses it to read already-linked users from:
- Online Groups (joined cloud_group_members rows)
- Attendance (accepted, active, linked staff and their linked workplace owner)
- Supplier (accepted supplier connections through get_my_supplier_connections())

Run the SQL file above manually in Supabase Dashboard -> SQL Editor before
using the new Contacts page. No existing tables or stored names are modified.

UI behavior:
- Chat inbox floating action now shows only the person-add icon and opens Contacts.
- Contacts page lists linked users plus existing accepted direct-chat contacts.
- Tapping a contact opens/reuses that person's direct chat.
- Add People and Group actions are on the Contacts page.
- Returning from a chat opened through Contacts returns to Contacts.
- Contacts use linked database user IDs and database-stored names; duplicate
  users across sources are merged into one row and source names are shown.

Build verification:
The source patch was inspected, but Gradle compilation could not be completed
in the patching environment because the Gradle distribution download was blocked
by unavailable network access. Please run the project's normal Gradle build
locally after applying the patch.

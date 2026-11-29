Ledger Supplier Flow Fix
========================

Files included
--------------
1. android/app/src/main/java/com/ledger/app/ui/HomeScreen.kt
2. android/app/src/main/java/com/ledger/app/ui/SupplyScreen.kt
3. supabase/migrations/20261129210000_supplier_partial_quantity_validation.sql

Changes
-------

Home / Supply Network visibility
- Supply Network remains hidden when Ledger Online is not connected.
- After session restoration, the card is shown only when at least one buyer/supplier
  connection or an incoming/outgoing pending supplier request exists.
- The initial session-loading state no longer clears the locally cached summary
  before restoreSession() has completed. This was preventing the cached card from
  appearing immediately.
- Incoming and outgoing request counts are both cached and shown.

Order item loading and refresh
- Item lines are prefetched when a connection's order history opens.
- The card no longer displays a misleading "View Items (0)" while item data is
  still loading; it shows "Loading items..." / "View Items" until loaded.
- Item cache is invalidated after an order action and whenever updated_at changes.
- While a connection's order history is open, order status is refreshed every
  10 seconds. Changed orders have their item cache invalidated and reloaded.

Partial quantity validation
- Client rejects a partial response unless at least one item quantity is strictly
  below its requested quantity.
- Supabase RPC now independently enforces the same rule, so the validation cannot
  be bypassed by an older client or a direct RPC call.
- Quantities above requested, negative quantities, incomplete line sets, and
  revisions where all quantities remain unchanged are rejected.
- At least one item must remain above zero.

Apply
-----

From the Ledger project root, extract/overwrite the two Kotlin files and migration.
For example:

  cd ~/Downloads
  unzip -o Ledger_Supplier_Flow_Fix.zip -d ~/Desktop/Ledger

Apply the new Supabase migration before testing the partial-approval flow.
If this project is linked to the correct Supabase project and you normally use
the Supabase CLI:

  cd ~/Desktop/Ledger
  supabase db push

Otherwise apply the migration SQL through the established database migration
process for this project.

Then build:

  cd ~/Desktop/Ledger/android
  ./gradlew assembleDebug

Verification notes
------------------
The source changes and migration were reviewed for the described logic. The
Android build and live Supabase deployment have not been run in this environment.

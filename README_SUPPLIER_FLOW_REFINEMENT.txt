Align Ledger — Supplier Flow Refinement

Files included:
- android/app/src/main/java/com/ledger/app/ui/HomeScreen.kt
- android/app/src/main/java/com/ledger/app/ui/StockManagementScreen.kt
- android/app/src/main/java/com/ledger/app/ui/SupplyScreen.kt
- android/app/src/main/java/com/ledger/app/supplier/SupplierOrderRepository.kt
- supabase/migrations/20261129200000_supplier_invite_outbox_and_cancel.sql

Changes:
1. Moved Add Supplier entry into Home's "What would you like to add?" modal.
2. Removed the supplier selection card from Create Purchase Order.
3. Send to Supplier now opens Select Supplier; selecting a connected supplier sends the order.
4. Supply screen now contains incoming requests (Accept/Reject) and outgoing requests (Cancel).
5. Home's Supply card is visible when there are accepted connections or pending incoming/outgoing requests.
6. Added Purchase Orders History. It opens a connected account list; selecting an account shows only orders linked to that account.
7. Existing order actions (Accept, Partial, Reject, Approve Revision, Delivered, Cancelled) are retained in the filtered history view.

Apply the SQL migration in Supabase SQL Editor before installing the updated app:
20261129200000_supplier_invite_outbox_and_cancel.sql

Then extract the ZIP at the Ledger project root and run:
cd ~/Desktop/Ledger/android
./gradlew assembleDebug

Build has not been run against the complete Android project in this environment.

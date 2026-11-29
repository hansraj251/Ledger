Align Ledger — Supply page cleanup and connection management

Included files:
- android/app/src/main/java/com/ledger/app/ui/SupplyScreen.kt
- android/app/src/main/java/com/ledger/app/supplier/SupplierOrderRepository.kt
- supabase/migrations/20261129201000_supplier_connection_manage.sql

Changes:
1. Removed section headings and empty-state text for incoming requests, sent requests and connected accounts.
2. Removed the Purchase Orders History card and intermediate account-picker page. Tapping a connected supplier/buyer opens that account's orders directly.
3. Long-press a connected supplier/buyer card to edit its local display name or permanently delete the connection.
4. Rename is private to the current account; the other participant's label is not changed.
5. Permanent deletion removes all purchase orders and their line items associated with that connection for both participants. A confirmation dialog is required.

Apply the SQL migration in Supabase SQL Editor before testing the updated app. Then extract this ZIP at the Ledger project root and run:
cd ~/Desktop/Ledger/android
./gradlew assembleDebug

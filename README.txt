Ledger Supplier Order UI Fix

Changes in SupplyScreen.kt:
1. While the supplier is editing a partial order, Accept and Reject remain disabled. The Partial button is also disabled to prevent entering the editor twice. The supplier can submit the revised quantities or cancel editing.
2. Order status labels are now viewer-role-aware, using SupplierOrderRecord.viewerRole returned by get_my_supplier_orders(). This changes only the UI wording; database status values and workflow transitions are unchanged.

Apply by extracting this ZIP into the Ledger project root, then run:
cd ~/Desktop/Ledger/android
./gradlew assembleDebug

No Supabase migration is required.

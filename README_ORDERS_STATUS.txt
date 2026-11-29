Align Ledger - Orders Status Card Patch

Files:
- android/app/src/main/java/com/ledger/app/ui/SalesDashboardScreen.kt
- android/app/src/main/java/com/ledger/app/ui/OrdersScreen.kt (new)

Changes:
1. Adds an Orders card immediately below Stock on Sales & Inventory.
2. Opens a dedicated Orders screen using the existing SupplierOrderRepository and get_my_supplier_orders / get_supplier_purchase_order_items RPCs.
3. Shows sent and received orders, participant, created date, current status and expandable item quantities.
4. Adds status filters: All, Awaiting, Accepted, Completed, Rejected.
5. Does not add or modify any SQL migration and does not change the existing Supply screen's accept/partial/reject/delivery actions.

Apply from the Ledger repository root:
  cd ~/Desktop/Ledger
  unzip -o ~/Downloads/Ledger_Orders_Status_Patch.zip

Then build:
  cd ~/Desktop/Ledger/android
  ./gradlew assembleDebug

No Supabase SQL changes are required for this UI patch. The existing supplier purchase-order migration and repository RPCs must already be applied, as in the previous supplier-order feature patch.

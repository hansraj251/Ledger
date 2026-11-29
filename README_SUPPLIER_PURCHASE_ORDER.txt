ALIGN LEDGER — SUPPLIER & PURCHASE ORDER PATCH

FILES
- android/app/src/main/java/com/ledger/app/supplier/SupplierOrderRepository.kt
- android/app/src/main/java/com/ledger/app/ui/SupplyScreen.kt
- android/app/src/main/java/com/ledger/app/ui/StockManagementScreen.kt
- android/app/src/main/java/com/ledger/app/ui/HomeScreen.kt
- android/app/src/main/java/com/ledger/app/MainActivity.kt
- supabase/migrations/20261129193000_supplier_purchase_orders.sql

INSTALLATION
1. Apply the SQL migration in Supabase SQL Editor first:
   supabase/migrations/20261129193000_supplier_purchase_orders.sql
   Do not install the Android changes unless the SQL completes successfully.

2. Extract this ZIP into the Ledger repository root, preserving folders:
   cd ~/Desktop/Ledger
   unzip -o ~/Downloads/Ledger_Supplier_Purchase_Order_Patch.zip

3. Build:
   cd ~/Desktop/Ledger/android
   ./gradlew assembleDebug

WORKFLOW
- In Stock > Create Purchase Order, add a supplier using Name and Gmail.
- The request is visible to the account using that verified Gmail on its Home screen after its Home data refreshes (for example, when the app is opened/resumed).
- Once accepted, the sender can refresh the supplier list, select the supplier and send the PO from the existing preview.
- Supplier can Accept, Partially Accept (reduce quantities only; zero is allowed for an individual line, but at least one line must remain positive), or Reject.
- A partial response goes to the sender for approval. Approval moves it to the supplier's Pending Delivery state.
- Supplier can then mark it Delivered or Cancelled.
- Supply shows accepted connections and sent/received orders for the signed-in account.

IMPORTANT SCOPE NOTES
- Send to Supplier transfers the structured order (item name, description, unit, quantity and note) into the in-app Supply workflow. It does not upload the generated PDF file as an attachment. Existing Download PDF and Share PDF remain available; generated PDFs include the selected supplier name/email.
- This patch does not automatically change local stock quantities when an order is accepted or delivered.
- Home requests are refreshed when Home data is loaded/resumed; this patch does not add push notifications or live realtime alerts.
- The uploaded source archive did not include the full Gradle project/build files or the full database source, so a full Gradle build could not be run during patch preparation. Run assembleDebug after applying and share the first error output if anything fails.

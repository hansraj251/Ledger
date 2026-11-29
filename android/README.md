# Align Ledger – Stock Purchase Order Update

This patch updates only `StockManagementScreen.kt`.

## Changes
- Adds each stock item's saved description beneath its name in the Purchase Order preview and PDF.
- Removes the top banner card containing “Build your item list” from the Create Purchase Order page.
- Keeps quantity entry, saved unit, optional note, PDF preview, download and share behavior unchanged.
- Does not change Room entities, database schema, stock quantities, or movement history.

## Apply on macOS
From `~/Desktop/Ledger/android`:

```bash
cp app/src/main/java/com/ledger/app/ui/StockManagementScreen.kt \
app/src/main/java/com/ledger/app/ui/StockManagementScreen.kt.bak_order_desc_$(date +%Y%m%d_%H%M%S)

unzip -o ~/Downloads/Ledger_Stock_Order_Description_Patch.zip -d .

./gradlew assembleDebug
```

After a successful build, connect the Android device and run `./gradlew installDebug`.

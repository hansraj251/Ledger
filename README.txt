# Online Party modal premium-white patch

## Changes
- Restyles the invitation modal as a clean white premium dialog.
- Changes the modal and toolbar wording to **Add Online Party**.
- Preserves the existing Gmail invitation call, validation, loading state, success handling, and error handling.

## Apply

```bash
cd ~/Desktop/Ledger
unzip -o ~/Downloads/Online_Party_Modal_Premium_Patch.zip -d .
python3 apply_online_party_modal_patch.py
cd android
./gradlew :app:compileDebugKotlin
```

The script validates all expected source anchors before writing. If validation fails, no source changes are made.

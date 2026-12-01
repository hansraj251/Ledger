# Online Party Visual Redesign Patch

This patch updates only `OnlinePartyScreen.kt` and preserves the existing Online Party repository calls, request/approval workflow, settlement operations, interest operations, and connection handling.

## Visual changes
- Adds an Offline-Party-inspired prominent Receivable/Payable balance card.
- Separates interest account access from the primary balance hierarchy.
- Adds a dedicated New Transaction card with explicit approval messaging.
- Gives pending requests, approvals, transactions, settlements, and interest entries clearer visual hierarchy.
- Shows settled and remaining principal together.
- Displays Interest You Got and Interest You Gave totals separately.
- Moves recent request updates after the ledger content to reduce clutter near the top.

## Apply
From the Ledger repository root:

```bash
unzip -o ~/Downloads/OnlineParty_Visual_Redesign_Patch.zip -d .
cd android
./gradlew :app:assembleDebug
```

Only `android/app/src/main/java/com/ledger/app/ui/OnlinePartyScreen.kt` is included. No Offline Party, Online Group, Supabase schema, or notification files are modified.

This patch has not been built against the user's local checkout. Run the Gradle build after applying it and share any compiler output if a fix is needed.

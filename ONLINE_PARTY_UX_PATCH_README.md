# Online Party UX refinement patch

This incremental patch updates only `OnlinePartyScreen.kt`.

Changes:
- Makes the accepted Online Party ledger content vertically scrollable while keeping the connections `LazyColumn` independent.
- Adds a refresh action for the connection list and selected ledger.
- Shows settled and outstanding principal on each transaction.
- Displays readable request details instead of raw JSON in approval cards.
- Adds an optional response-note field for approval/rejection.
- Shows recent approved/rejected requests submitted by the current user.

No Offline Party, Online Group, Supabase schema, notification worker, or other source files are changed.

Apply from the Ledger repository root:

```bash
unzip -o ~/Downloads/OnlineParty_UX_Patch.zip -d .
```

Then build:

```bash
cd android
./gradlew :app:assembleDebug
```

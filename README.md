# Online Party – Complete UI Redesign Patch

This patch replaces only:

`android/app/src/main/java/com/ledger/app/ui/OnlinePartyScreen.kt`

It is based on the supplied Offline Party source (`PartyLedgerScreen.kt`, `LedgerTheme.kt`, and `InterestCalculator.kt`) and the current Online Party screen from the prior visual-redesign fix package.

## Design changes

- Uses the existing Ledger Material theme: background/surface, primary blue, error red, tertiary green, typography and dark-mode-aware colors.
- Main balance is calculated from confirmed Online Party principal transactions less approved settlements. It no longer incorrectly uses the accrued-interest position as the principal balance.
- Balance direction follows Offline Party semantics: receivable is red, payable is green, settled is primary blue.
- Transaction composer is inline and follows the Offline Party hierarchy: You Gave/You Got, amount, rate, date, note and primary submit action. The action explicitly requests approval.
- Transaction history uses the Offline Party card radius, icon circle, red/green direction accents, red/green border rules, and yellow border for fully settled records.
- Interest Account is a separate page opened from the `Int.` action in the balance card. It is not embedded in the ledger history.
- Interest Account displays receivable and payable accrual/receipt/payment separately. It does not net receivable and payable interest.
- Interest Account has summary cards, a dedicated add-interest form, maximum-allowed display, and interest history with request-edit/request-delete actions.
- Approval-required requests and recent request updates remain present.

## Preserved behavior

- Existing Online Party repository and Supabase RPC names are unchanged.
- Invitation, accept/reject/cancel, transaction add/edit/delete, settlement add/edit/delete, interest add/edit/delete, and approval/rejection workflows remain connected to the existing repository calls.
- Offline Party, Online Group, MainActivity, theme, database, migrations, and notification service are not modified by this patch.
- No EMI or Reports UI is added.

## Apply

From the Ledger project root:

```bash
unzip -o ~/Desktop/OnlineParty_Complete_UI_Redesign.zip -d .
cd android
./gradlew :app:assembleDebug
```

The patch has been checked for Kotlin delimiter/syntax structure in this preparation environment, but a full Android Gradle build has not been run here. Run the Gradle command above and share the complete output if any compiler error occurs.

# Online Party Android implementation patch

This patch adds an independent Online Party Android module and a Home screen entry point.

## Files added
- `android/app/src/main/java/com/ledger/app/onlineparty/OnlinePartyRepository.kt`
- `android/app/src/main/java/com/ledger/app/ui/OnlinePartyScreen.kt`

## Existing files updated
- `android/app/src/main/java/com/ledger/app/ui/HomeScreen.kt`
  - Adds an Online Party entry card under All / Parties filters.
- `android/app/src/main/java/com/ledger/app/MainActivity.kt`
  - Adds a separate Online Party screen route.

## Apply
From the Ledger repository root:

```bash
unzip -o ~/Downloads/OnlineParty_Android_Patch.zip -d .
```

Then build:

```bash
cd android
./gradlew :app:assembleDebug
```

The patch does not edit Offline Party or Online Group source files, database tables, migrations, or RPCs.

## Implemented in this patch
- Send Gmail invitation; accept, reject, and cancel invitations.
- Load accepted connections and Online Party ledger records.
- Principal transaction add/edit/delete requests.
- Interest Account entry add/edit/delete requests.
- Settlement add/edit/delete requests.
- Other-party approval / rejection flow.
- Shared interest position display.
- Creator/counterparty direction conversion for editing entries.

## Important scope note
This is the first Android integration patch against the Phase 1 / Phase 2A / Phase 2B schema and RPCs. It has not been compiled against the full local Ledger checkout in this environment. Run the build command above and share any compiler output for a targeted correction. Push-notification delivery for Online Party still requires a server-side notification trigger/outbox integration; this patch reuses the existing authenticated Supabase client but does not claim that FCM notifications are wired for these new tables.

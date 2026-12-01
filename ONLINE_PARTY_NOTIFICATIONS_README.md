# Align Ledger — Online Party push notifications

This patch adds Online Party notification delivery using the existing Firebase FCM token table and the existing `send-group-notifications` Edge Function worker. It does not change Offline Party or Online Group business logic.

## Notification events

- `online_party_invitation_received`
- `online_party_invitation_accepted`
- `online_party_invitation_rejected`
- `online_party_invitation_cancelled`
- `online_party_approval_required`
- `online_party_request_approved`
- `online_party_request_rejected`

The payload includes `connection_id` and, for approval events, `online_party_request_id`. Opening an Online Party notification opens the Online Party area. If the connection is already accepted, the matching ledger opens; invitation notifications open the connection list so the user can explicitly accept/reject.

## Apply in this order

### 1. Apply the database migration

Run `supabase/migrations/20261201190000_online_party_notifications.sql` in Supabase SQL Editor.

Prerequisites: Online Party Phase 1, Phase 2A and Phase 2B migrations must already be installed. This migration adds only the notification outbox, notification triggers and the service-role claim RPC.

The migration creates an `auth.users` trigger so invitations sent to an email before account registration can be pushed after that email is confirmed. Acceptance remains explicit; no account is auto-connected.

### 2. Update and deploy the existing Edge Function

Replace the current file:

`supabase/functions/send-group-notifications/index.ts`

with the included file at:

`supabase/functions/send-group-notifications/index.ts`

Then deploy the same function (do not create a second worker or cron job):

```bash
supabase functions deploy send-group-notifications
```

The function continues to process the existing Group and Supplier outboxes and now also claims `online_party_notification_outbox`. It uses the same existing Supabase and Firebase secrets; no service-role key or FCM private key belongs in the Android app.

The existing scheduled invocation of `send-group-notifications` must remain enabled. If the existing worker is not scheduled, outbox rows will queue but not be delivered until the worker is invoked by the trusted scheduler.

### 3. Apply Android files

From the Ledger repository root, unzip the included patch:

```bash
unzip -o ~/Downloads/OnlineParty_Notifications_Patch.zip -d .
```

It updates:
- `android/app/src/main/java/com/ledger/app/cloudgroup/LedgerFirebaseMessagingService.kt`
- `android/app/src/main/java/com/ledger/app/MainActivity.kt`
- `android/app/src/main/java/com/ledger/app/ui/OnlinePartyScreen.kt`

The FCM token registration remains the existing `FcmTokenRepository` flow.

### 4. Build the app

```bash
cd android
./gradlew :app:assembleDebug
```

## Basic verification

After the SQL migration, a test invitation or approval action should create an outbox row:

```sql
SELECT
    id,
    recipient_user_id,
    data->>'type' AS notification_type,
    data->>'connection_id' AS connection_id,
    data->>'online_party_request_id' AS request_id,
    status,
    attempts,
    last_error,
    created_at,
    processed_at
FROM public.online_party_notification_outbox
ORDER BY created_at DESC
LIMIT 30;
```

Expected lifecycle: `pending` -> `processing` -> `sent`. If no active device token exists, the worker retries and eventually marks the row `failed` after eight attempts. Check that the recipient is signed in on a device where FCM token registration has completed.

## Scope / limitations

- The SQL migration and Edge Function replacement are supplied but must be applied/deployed in the user's Supabase project.
- This patch has not been executed against the live Supabase project or compiled on the user's Mac. Run the build after applying it.
- Actual push delivery requires an active FCM device token and the existing scheduled worker.
- The app routes to the Online Party list or accepted connection ledger; it does not attempt to auto-approve any request.

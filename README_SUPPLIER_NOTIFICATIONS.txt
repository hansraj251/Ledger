Align Ledger — Supplier & Purchase Order Push Notifications

Included:
1. supabase/migrations/20261129202000_supplier_notifications.sql
2. supabase/functions/send-group-notifications/index.ts (updated existing worker)
3. android/app/src/main/java/com/ledger/app/cloudgroup/LedgerFirebaseMessagingService.kt

Notification events:
- Supplier connection request received
- Supplier connection request accepted / rejected / cancelled
- Purchase order received
- Purchase order accepted / rejected
- Supplier partial acceptance requiring sender approval
- Sender approved / rejected supplier's revised quantities
- Supplier marked order delivered / cancelled

Implementation:
- Database triggers enqueue events in supplier_notification_outbox in the same transaction
  as the supplier connection/order state change.
- The existing send-group-notifications Edge Function now claims both group and supplier
  notification queues and sends FCM data messages to all active devices for the recipient.
- Existing FCM token registration and Firebase service are reused.
- Failed sends are retried by the existing worker schedule; after 8 attempts the event is
  marked failed. Invalid FCM tokens are deactivated.
- Notifications are shown by the Android FirebaseMessagingService, including when the app
  is in the background. Tapping opens Ledger.

Apply and deploy:
1. Run supabase/migrations/20261129202000_supplier_notifications.sql in Supabase SQL Editor.
2. Replace/extract the updated Edge Function file into the project.
3. From the project root, deploy:
   supabase functions deploy send-group-notifications
4. Keep the existing Edge Function secrets unchanged:
   FCM_PROJECT_ID, FCM_CLIENT_EMAIL, FCM_PRIVATE_KEY, NOTIFICATION_WORKER_SECRET.
   SUPABASE_URL and SUPABASE_SERVICE_ROLE_KEY are supplied by Supabase.
5. Extract the Android service file into the project.
6. Build/install:
   cd ~/Desktop/Ledger/android
   ./gradlew assembleDebug
   ./gradlew installDebug

Important:
- The existing send-group-notifications worker must already be invoked by your current
  scheduler/cron/webhook for notifications to be delivered automatically. This patch
  reuses that existing invocation; it does not create a new scheduler.
- The recipient must have a registered active FCM token and Android notification
  permission. If an email has no registered Ledger account, there is no device to notify.
- Existing group/attendance notification behavior and queue are preserved.
- This package does not contain Firebase private keys or service-role credentials.

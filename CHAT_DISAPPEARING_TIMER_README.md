# Chat disappearing messages and per-message timer patch

## What this patch adds

- Conversation retention choices: 24 Hours, 7 Days, 90 Days, 2 Years.
- Default retention: 2 Years for existing and new conversations.
- Direct chat: either accepted participant may change the retention.
- Group chat: only `chat_conversations.created_by` (the group owner/creator) may change it.
- Per-message timer: 1 to 1,440 minutes (1 minute to 24 hours), selectable with a minute-granularity slider.
- The message bubble shows a live countdown after the server accepts the message.
- For an offline queued message, the bubble says `Timer starts when sent`; the timer begins from the server-side insert time, not the device's local draft time.
- Effective expiry is the earlier of the conversation retention and the per-message timer.
- Expiry is enforced in message reads, inbox previews, RLS-backed reads, attachment reads and server cleanup.
- Expired rows are permanently deleted. Existing FK cascades remove message reactions, delivery/read receipts, hidden-message rows and reply references.
- PDF Storage object paths are queued and removed by a privileged Edge Function.
- An idempotency tombstone prevents a delayed offline retry from recreating an already-expired message.
- Room migration 46 -> 47 adds local timer and expiry fields without destructive migration and backfills legacy cached messages with the default two-year expiry. Local cache, queue, reaction/receipt snapshots and downloaded PDF copies are pruned when expiry is observed.

## Files changed

Android:
- `android/app/src/main/java/com/ledger/app/chat/ChatRepository.kt`
- `android/app/src/main/java/com/ledger/app/data/ChatNormalizedEntities.kt`
- `android/app/src/main/java/com/ledger/app/data/LedgerDatabase.kt`
- `android/app/src/main/java/com/ledger/app/data/LedgerDatabaseProvider.kt`
- `android/app/src/main/java/com/ledger/app/ui/ChatScreen.kt`

Supabase:
- `supabase/migrations/20261203230000_chat_disappearing_and_timer_messages.sql`
- `supabase/functions/chat-expiry-cleanup/index.ts`
- `supabase/schedules/chat_expiry_schedule.sql`
- `supabase/config.toml`

## Apply and deploy

1. Review the SQL migration against the target Supabase project's current schema. It must be applied after `20261203220000_chat_message_reactions.sql`.
2. Apply migrations using the deployment method already used by the project (for example, `supabase db push` from the project root).
3. Deploy the Edge Function:
   ```bash
   supabase functions deploy chat-expiry-cleanup --no-verify-jwt
   ```
4. Set Edge Function secrets:
   ```bash
   supabase secrets set CHAT_EXPIRY_CRON_SECRET='YOUR_RANDOM_SECRET'
   ```
   `SUPABASE_SERVICE_ROLE_KEY` is injected by Supabase for the Edge Function; do not try to create a custom secret with the reserved `SUPABASE_` prefix. Generate a random cron secret locally with `openssl rand -hex 32`. Use the same value in the SQL schedule file.
5. Enable `pg_cron`, `pg_net` and Vault in Supabase Database -> Extensions. Supabase documents scheduled Edge Function invocation through `pg_cron` and `pg_net`, with secrets stored in Vault.
6. Replace the placeholders in `supabase/schedules/chat_expiry_schedule.sql` and run it once in the Supabase SQL Editor. The job calls cleanup every minute.
7. Verify the `chat-expiry-cleanup` Edge Function logs and Cron job run history before releasing the Android build.
8. Build and test the Android app. Room automatically migrates existing version-46 local databases to version 47.

## Important semantics

- `2_years` uses PostgreSQL `interval '2 years'` (calendar interval semantics).
- Changing the conversation retention recalculates expiry from each message's original server `created_at`, but it does not extend a message that has already expired. An expired message remains expired even if the retention is later lengthened.
- An individual timer starts at the server's message insertion time. For offline queued messages this means the timer does not run while the message is waiting for network delivery.
- The database hides expired messages immediately, while the scheduled cleanup permanently deletes them on the next cleanup run. Storage attachment deletion follows the cleanup queue.
- No message can be made to reappear by retrying its old client message ID after permanent deletion.

## Validation status

The source transformations and migration wiring have been checked for expected file names, signatures and call sites. This environment cannot run the user's Android Gradle build or apply SQL to the live Supabase project. Run the Android build and apply the SQL to a staging Supabase project first. Do not deploy to production until the SQL migration and scheduled Edge Function have been verified there.

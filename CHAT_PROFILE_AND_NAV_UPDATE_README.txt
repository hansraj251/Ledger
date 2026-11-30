Align Ledger - Chat Navigation and Profile Update

Changes included:
- Wired the Chat footer destination from Home, Daily Expenses, Group Sharing, Sales, Write, and Calculate sections. Each callback resets competing section visibility before opening Chat.
- Replaced the Chat inbox three-dot action that opened the Home sidebar with a Chat-only navigation drawer.
- Added the signed-in user's profile at the top of the Chat drawer.
- Added editable profile name, profile photo upload, status, and about fields.
- Profile name is saved in Supabase auth user metadata (both full_name and name). Existing Chat search/inbox/group-member RPCs read these metadata fields, so the updated name is reflected in direct chats and group member lists.
- Profile photos are uploaded to the public `chat-avatars` bucket with per-user storage write policies.
- Added Coil Compose to render the profile photo.

Files changed:
- android/app/src/main/java/com/ledger/app/MainActivity.kt
- android/app/src/main/java/com/ledger/app/ui/ChatScreen.kt
- android/app/src/main/java/com/ledger/app/chat/ChatRepository.kt
- android/app/src/main/java/com/ledger/app/ui/GroupSharingScreen.kt
- android/app/src/main/java/com/ledger/app/ui/SalesDashboardScreen.kt
- android/app/src/main/java/com/ledger/app/ui/WriteScreen.kt
- android/app/src/main/java/com/ledger/app/ui/CalculateScreen.kt
- android/app/src/main/java/com/ledger/app/ui/DailyExpenseScreen.kt
- android/app/build.gradle.kts
- supabase/migrations/20261201090000_chat_user_profile.sql

Supabase:
Run only `supabase/migrations/20261201090000_chat_user_profile.sql` manually in the Supabase SQL Editor, after the earlier Chat migrations have been applied. Do not run `supabase db push --remote` if your practice is to apply migrations manually, because that command may propose every pending migration in the local folder.

Build:
Run `cd ~/Desktop/Ledger/android && ./gradlew assembleDebug` after applying the ZIP. This environment could not download Gradle 9.7.1, so a complete Android build was not available here. The Kotlin delimiter/structure checks passed, but local compilation and device testing remain required.

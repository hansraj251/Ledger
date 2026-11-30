ALIGN LEDGER — CHAT PROFILE, DELETE CHAT & PROFILE PHOTO UPDATE

Files in this patch
-------------------
1. android/app/src/main/java/com/ledger/app/ui/ChatScreen.kt
   - Replaces the contact-profile modal with a full-screen Contact Profile page.
   - Uses a large profile image, profile name/email/status/about and saved-contact-name field.
   - Uses two buttons per action row: Save name + Block/Unblock; Clear chat + Delete chat.
   - Adds the Delete Chat confirmation and returns to the previous inbox/Contacts screen.
   - Shows contact profile photos in direct-chat headers, chat list, Contacts, Add People results,
     and group member lists/settings.

2. android/app/src/main/java/com/ledger/app/chat/ChatRepository.kt
   - Fetches permitted connected users' public profile metadata and avatar URLs.
   - Enriches Contacts, Add People results and group member records with avatar URLs.
   - Adds the chat_delete_chat RPC call.

3. supabase/migrations/20261201130000_chat_profile_avatars_and_delete_chat.sql
   - Extends Contacts to retain direct-chat contacts even after Delete Chat hides the conversation.
   - Adds a permission-filtered chat_get_user_profiles(uuid[]) RPC for profile photo/status/about.
   - Adds chat_delete_chat(uuid), which hides and clears the chat for the current user only,
     preserving the saved contact label and direct-pair record.

Apply
-----
1. Back up the two Kotlin files, then extract this ZIP into the Ledger project root.
2. Open the migration file listed above and run its complete SQL in Supabase Dashboard > SQL Editor.
3. Build from the Android project directory:
   ./gradlew clean assembleDebug

Behavior notes
--------------
- Clear Chat removes the message history from the current user's view but keeps the conversation
  in Chat.
- Delete Chat clears and hides the conversation only for the current user. The other participant's
  history is not deleted. The person remains in Contacts because the direct-pair record is retained.
- Feature-linked contact names (Online Groups, Attendance, Supplier) continue to come from their
  source database fields. Avatar URLs are read from the user's auth metadata and do not alter names.
- Profile images appear only when the other user has set an avatar_url in their Chat profile.

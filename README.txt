Align Ledger - Chat UI update

Files included:
1. android/app/src/main/java/com/ledger/app/ui/ChatScreen.kt
2. android/app/src/main/AndroidManifest.xml

Changes:
- Chat inbox cloud status control now checks/restores the Ledger Online session when tapped.
- Chat inbox automatically checks the persisted Ledger Online session when the Chat section opens.
- Cloud icon and status spacing aligned more closely with Home search field.
- Delete Group, Remove Member, Transfer Ownership, and Leave Group confirmations use white rounded premium dialogs.
- Member removal action is now a delete icon; ownership transfer action is now an icon.
- Message composer is raised above the keyboard, has bottom spacing, and is slightly shorter.
- Activity uses adjustResize so the conversation header remains pinned while the keyboard is visible.

No Supabase migration or repository logic changed.

Build status: Gradle build could not be run in this environment because Gradle 9.7.1 distribution could not be downloaded (network unavailable). Kotlin source delimiter/syntax checks and AndroidManifest XML parsing passed.

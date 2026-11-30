Chat Profile UI Fix

Files:
- android/app/src/main/java/com/ledger/app/ui/ChatScreen.kt

Changes:
- Fixed Kotlin string interpolation for the saved contact label. It now renders the contact title (for example, HR), not ChatConversation(...).title.
- Made peer read-status lookup best-effort. If the read-status RPC rejects a blocked conversation, it no longer sets the conversation error banner or interrupts message loading/sending.
- Removed the explanatory text below the Chat actions buttons.

Apply from the project root by extracting this ZIP. A backup of ChatScreen.kt is recommended before replacing it.

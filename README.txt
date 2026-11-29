Supplier Purchase Order compile fix

The previous patch accidentally passed onSupplyClick to WriteScreen instead of HomeScreen.
This replacement MainActivity.kt moves that callback to the HomeScreen invocation, where
HomeScreen declares the onSupplyClick parameter and displays the Supply card.

From the Ledger project root, copy the included file over:
android/app/src/main/java/com/ledger/app/MainActivity.kt

Then run from android/:
./gradlew assembleDebug

Align Property - Phase 3 Android patch

Contents:
- MainActivity.kt: routes Property Explore to Details and Add Property screens.
- PropertyRepository.kt: public detail/image reads; authenticated draft creation, private photo upload, metadata insert, and submit-for-review RPC.
- PropertyDetailScreen.kt: public listing details and signed photo URLs.
- PropertyAddScreen.kt: owner/agent form, rent/sale, location, property specs, multi-photo picker (up to 10 photos), first photo as cover.

Apply only to the matching paths under android/app/src/main/java/com/ledger/app/.
Back up the four target files before replacing them.

No SQL migration is included. The Property migration was already applied to Production and must not be run again.

Important:
- Each photo is uploaded in its original format and must be <= 10 MB; supported formats are JPG, PNG, WebP.
- A new listing is inserted as draft, photos and metadata are uploaded, then property_submit_for_review is called.
- If upload fails midway, a private draft and any successfully uploaded photos may remain. Clean-up/retry UX is not included in this phase.
- Contact publisher is intentionally a placeholder; property-specific Chat integration is a later phase.
- This patch has not been built on the user's Mac. Run :app:compileDebugKotlin after applying and report any errors.

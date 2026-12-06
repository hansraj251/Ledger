# PremiumBillingManager integration

The full replacement `PremiumBillingManager.kt` is included at its normal source path. It:

- Adds `marketplacePremium` as a separate state field; `isPremium` retains its previous app-entitlement behavior.
- Calls the Marketplace verification Edge Function for each PURCHASED lifetime/yearly product during purchase updates and owned-purchase refresh/restore.
- Deduplicates simultaneous verification requests by a locally computed SHA-256 fingerprint of the token.
- Does not log or persist the raw token.
- Sets Marketplace Premium only when the authenticated server response says both `verified=true` and `marketplacePremium=true`.
- Fails closed for Marketplace on verification error without changing the existing app `isPremium` value.
- Cancels its IO verification scope in `close()`.

The existing yearly subscription still requires the existing Drive account argument and the original Google Drive ownership binding remains untouched. This patch does not add a new purchase product or alter the Play Console product IDs.

After copying, search the app for `PremiumBillingState` and check any positional constructor calls or exhaustive destructuring. The added property has a default value, so ordinary named/default construction remains source-compatible. If any UI needs to show Marketplace-specific status, read `state.marketplacePremium`; do not substitute `state.isPremium`.

/**
 * Marketplace Premium is granted only for a server-verified yearly
 * subscription whose allowed status and expiry are still valid.
 * Verification age does not determine subscription validity.
 */
export function hasMarketplacePremium(rows, nowMs = Date.now()) {
  return rows.some((row) => {
    if (row.entitlement_type !== "subscription") return false;

    if (!["active", "grace_period", "canceled"].includes(row.status)) {
      return false;
    }

    const expiresAt = Date.parse(row.expires_at ?? "");
    return Number.isFinite(expiresAt) && expiresAt > nowMs;
  });
}

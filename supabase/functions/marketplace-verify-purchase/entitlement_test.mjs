import { hasMarketplacePremium } from "./entitlement.mjs";

const now = Date.parse("2026-12-07T00:00:00.000Z");

function assertEqual(actual, expected, label) {
  if (actual !== expected) {
    throw new Error(`${label}: expected ${expected}, received ${actual}`);
  }
}

const subscription = (overrides = {}) => ({
  entitlement_type: "subscription",
  status: "active",
  expires_at: "2026-12-08T00:00:00.000Z",
  verified_at: "2026-12-01T00:00:00.000Z",
  ...overrides,
});

Deno.test("active yearly subscription remains valid beyond 72 hours", () => {
  assertEqual(hasMarketplacePremium([subscription()], now), true, "stale verification");
});

Deno.test("grace period remains valid before expiry", () => {
  assertEqual(
    hasMarketplacePremium([subscription({ status: "grace_period" })], now),
    true,
    "grace period",
  );
});

Deno.test("canceled subscription remains valid until expiry", () => {
  assertEqual(
    hasMarketplacePremium([subscription({ status: "canceled" })], now),
    true,
    "canceled before expiry",
  );
});

Deno.test("expired subscription is not premium", () => {
  assertEqual(
    hasMarketplacePremium([
      subscription({ expires_at: "2026-12-06T23:59:59.000Z" }),
    ], now),
    false,
    "expired subscription",
  );
});

Deno.test("on-hold subscription is not premium", () => {
  assertEqual(
    hasMarketplacePremium([subscription({ status: "on_hold" })], now),
    false,
    "on hold",
  );
});

Deno.test("paused subscription is not premium", () => {
  assertEqual(
    hasMarketplacePremium([subscription({ status: "paused" })], now),
    false,
    "paused",
  );
});

Deno.test("revoked subscription is not premium", () => {
  assertEqual(
    hasMarketplacePremium([subscription({ status: "revoked" })], now),
    false,
    "revoked",
  );
});

Deno.test("lifetime entitlement is not accepted", () => {
  assertEqual(
    hasMarketplacePremium([
      subscription({ entitlement_type: "lifetime" }),
    ], now),
    false,
    "lifetime entitlement",
  );
});

Deno.test("missing expiry is not premium", () => {
  assertEqual(
    hasMarketplacePremium([subscription({ expires_at: null })], now),
    false,
    "missing expiry",
  );
});

import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import { importPKCS8, SignJWT } from "npm:jose@5.9.6";
import { hasMarketplacePremium } from "./entitlement.mjs";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

const PACKAGE_NAME = "in.alignos.ledger";
const YEARLY_PRODUCT = "ledger_premium_yearly";
const GOOGLE_SCOPE = "https://www.googleapis.com/auth/androidpublisher";

type PurchaseRequest = { purchaseToken?: string; productId?: string; expectedUserId?: string };
type Verification = {
  productId: string;
  entitlementType: "subscription";
  status: "active" | "grace_period" | "canceled" | "expired" | "on_hold" | "paused" | "pending" | "revoked";
  expiresAt: string | null;
  orderId: string | null;
  purchaseTime: string | null;
};

function json(status: number, body: Record<string, unknown>) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

async function googleAccessToken(): Promise<string> {
  const raw = Deno.env.get("GOOGLE_PLAY_SERVICE_ACCOUNT_JSON");
  if (!raw) throw new Error("Google Play verification is not configured.");
  const account = JSON.parse(raw);
  if (!account.client_email || !account.private_key) throw new Error("Invalid Google service account secret.");

  const key = await importPKCS8(account.private_key, "RS256");
  const now = Math.floor(Date.now() / 1000);
  const assertion = await new SignJWT({ scope: GOOGLE_SCOPE })
    .setProtectedHeader({ alg: "RS256", typ: "JWT" })
    .setIssuer(account.client_email)
    .setAudience("https://oauth2.googleapis.com/token")
    .setIssuedAt(now)
    .setExpirationTime(now + 3600)
    .sign(key);

  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion }),
  });
  const data = await response.json();
  if (!response.ok || typeof data.access_token !== "string") {
    throw new Error("Google OAuth token exchange failed.");
  }
  return data.access_token;
}

async function googleGet(url: string, accessToken: string) {
  const response = await fetch(url, { headers: { Authorization: `Bearer ${accessToken}` } });
  const data = await response.json();
  if (!response.ok) {
    // Do not return Google's raw response, which may contain purchase/account metadata.
    throw new Error(`Google Play verification request failed (${response.status}).`);
  }
  return data;
}

async function sha256Hex(value: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function millisDate(value: unknown): string | null {
  if (typeof value !== "string" && typeof value !== "number") return null;
  const number = Number(value);
  if (!Number.isFinite(number) || number <= 0) return null;
  return new Date(number).toISOString();
}

async function verifyWithGoogle(productId: string, token: string, accessToken: string): Promise<Verification> {
  if (productId === YEARLY_PRODUCT) {
    const url = `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${PACKAGE_NAME}/purchases/subscriptionsv2/tokens/${encodeURIComponent(token)}`;
    const purchase = await googleGet(url, accessToken);
    const lineItem = Array.isArray(purchase.lineItems)
      ? purchase.lineItems.find((item: Record<string, unknown>) => item.productId === YEARLY_PRODUCT)
      : undefined;
    if (!lineItem) throw new Error("The purchase token does not match the requested subscription product.");

    const state = String(purchase.subscriptionState ?? "");
    const expiry = typeof lineItem.expiryTime === "string" ? new Date(lineItem.expiryTime) : null;
    const expiryValid = expiry !== null && Number.isFinite(expiry.getTime()) && expiry.getTime() > Date.now();
    let status: Verification["status"];
    switch (state) {
      case "SUBSCRIPTION_STATE_ACTIVE": status = expiryValid ? "active" : "expired"; break;
      case "SUBSCRIPTION_STATE_IN_GRACE_PERIOD": status = expiryValid ? "grace_period" : "expired"; break;
      case "SUBSCRIPTION_STATE_CANCELED": status = expiryValid ? "canceled" : "expired"; break;
      case "SUBSCRIPTION_STATE_ON_HOLD": status = "on_hold"; break;
      case "SUBSCRIPTION_STATE_PAUSED": status = "paused"; break;
      case "SUBSCRIPTION_STATE_PENDING": status = "pending"; break;
      default: status = "expired";
    }

    const latestOrderId = typeof purchase.latestOrderId === "string" ? purchase.latestOrderId : null;
    const startTime = typeof purchase.startTime === "string" ? new Date(purchase.startTime).toISOString() : null;
    return {
      productId,
      entitlementType: "subscription",
      status,
      expiresAt: expiryValid ? expiry!.toISOString() : (expiry?.toISOString() ?? null),
      orderId: latestOrderId,
      purchaseTime: startTime,
    };
  }

  throw new Error("Unsupported Marketplace Premium product.");
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json(405, { error: "Method not allowed." });

  try {
    const authorization = req.headers.get("Authorization") ?? "";
    const match = authorization.match(/^Bearer\s+(.+)$/i);
    if (!match) return json(401, { error: "Authentication required." });

    const supabaseUrl = Deno.env.get("SUPABASE_URL");
    const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
    const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    if (!supabaseUrl || !anonKey || !serviceRoleKey) throw new Error("Supabase function configuration is incomplete.");

    const authClient = createClient(supabaseUrl, anonKey, {
      auth: { persistSession: false, autoRefreshToken: false },
      global: { headers: { Authorization: `Bearer ${match[1]}` } },
    });
    const { data: authData, error: authError } = await authClient.auth.getUser(match[1]);
    if (authError || !authData.user) return json(401, { error: "Invalid or expired session." });

    const body = await req.json() as PurchaseRequest;
    const purchaseToken = body.purchaseToken?.trim();
    const productId = body.productId?.trim();
    const expectedUserId = body.expectedUserId?.trim();
    if (!expectedUserId || expectedUserId !== authData.user.id) {
      return json(409, { error: "The signed-in Ledger account changed. Refresh the session and try again." });
    }
    if (!purchaseToken || purchaseToken.length > 4096 || !productId) {
      return json(400, { error: "A valid purchase token and product ID are required." });
    }
    if (productId !== YEARLY_PRODUCT) {
      return json(400, { error: "Unsupported Marketplace Premium product." });
    }

    const [accessToken, tokenHash] = await Promise.all([
      googleAccessToken(),
      sha256Hex(purchaseToken),
    ]);
    const verified = await verifyWithGoogle(productId, purchaseToken, accessToken);

    const serviceClient = createClient(supabaseUrl, serviceRoleKey, {
      auth: { persistSession: false, autoRefreshToken: false },
    });
    const { data: claimRows, error: claimError } = await serviceClient.rpc("claim_marketplace_purchase", {
      p_user_id: authData.user.id,
      p_product_id: verified.productId,
      p_entitlement_type: verified.entitlementType,
      p_purchase_token_hash: tokenHash,
      p_purchase_order_id: verified.orderId,
      p_purchase_time: verified.purchaseTime,
      p_status: verified.status,
      p_expires_at: verified.expiresAt,
    });
    if (claimError) throw new Error("Unable to securely bind the verified purchase.");
    if (!Array.isArray(claimRows) || claimRows.length === 0 || claimRows[0]?.user_id !== authData.user.id) {
      return json(409, { error: "This Google Play purchase is already linked to another account." });
    }

    // Return the entitlement for the entire signed-in Supabase account, not
    // merely the purchase token verified by this request. The Android client
    // verifies all currently-owned tokens sequentially and applies the final
    // account-level result only after the complete refresh succeeds.
    const { data: accountPurchases, error: accountPurchasesError } = await serviceClient
      .from("marketplace_purchases")
      .select("entitlement_type,status,expires_at,verified_at")
      .eq("user_id", authData.user.id);

    if (accountPurchasesError) {
      throw new Error("Unable to calculate Marketplace Premium entitlement.");
    }

    return json(200, {
      verified: true,
      marketplacePremium: hasMarketplacePremium(accountPurchases ?? []),
      status: verified.status,
      expiresAt: verified.expiresAt,
    });
  } catch (error) {
    console.error("marketplace-verify-purchase failed:", error instanceof Error ? error.message : "unknown error");
    return json(400, { error: error instanceof Error ? error.message : "Purchase verification failed." });
  }
});

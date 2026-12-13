import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { ...corsHeaders, "Content-Type": "application/json" } });
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return jsonResponse({ error: "Method not allowed." }, 405);
  const token = (req.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
  if (!token) return jsonResponse({ error: "Authentication required." }, 401);
  const url = Deno.env.get("SUPABASE_URL");
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !serviceKey) return jsonResponse({ error: "Server configuration is incomplete." }, 500);
  const admin = createClient(url, serviceKey, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: authData, error: authError } = await admin.auth.getUser(token);
  if (authError || !authData.user) return jsonResponse({ error: "Invalid session." }, 401);
  let body: { book_id?: string };
  try { body = await req.json(); } catch { return jsonResponse({ error: "Invalid request body." }, 400); }
  const bookId = body.book_id ?? "";
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(bookId)) {
    return jsonResponse({ error: "Invalid book ID." }, 400);
  }

  const { data: entitlement, error: entitlementError } = await admin.from("marketplace_purchases")
    .select("id,status,expires_at,product_id,entitlement_type")
    .eq("user_id", authData.user.id)
    .eq("product_id", "ledger_premium_yearly")
    .eq("entitlement_type", "subscription")
    .in("status", ["active", "grace_period", "canceled"])
    .gt("expires_at", new Date().toISOString())
    .order("expires_at", { ascending: false })
    .limit(1)
    .maybeSingle();
  if (entitlementError) {
    console.error("read-book-full entitlement lookup failed", entitlementError.message);
    return jsonResponse({ error: "Unable to verify Premium entitlement. Please try again." }, 500);
  }
  if (!entitlement) return jsonResponse({ error: "Ledger Premium is required to read the full book.", premium_required: true }, 403);

  const { data: book, error: bookError } = await admin.from("read_books")
    .select("full_epub_path").eq("id", bookId).eq("status", "published").maybeSingle();
  if (bookError || !book?.full_epub_path) return jsonResponse({ error: "Full EPUB is not available for this published book." }, 404);
  const { data: signed, error: signedError } = await admin.storage.from("read-books")
    .createSignedUrl(book.full_epub_path, 120, { download: false });
  if (signedError || !signed?.signedUrl) return jsonResponse({ error: "Unable to create full-book access." }, 500);
  return jsonResponse({ signed_url: signed.signedUrl, expires_in: 120 });
});

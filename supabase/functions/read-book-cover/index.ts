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
  let body: { book_id?: string };
  try { body = await req.json(); } catch { return jsonResponse({ error: "Invalid request body." }, 400); }
  const bookId = body.book_id ?? "";
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(bookId)) return jsonResponse({ error: "Invalid book ID." }, 400);
  const url = Deno.env.get("SUPABASE_URL");
  const key = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !key) return jsonResponse({ error: "Server configuration is incomplete." }, 500);
  const admin = createClient(url, key, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: authData, error: authError } = await admin.auth.getUser(token);
  if (authError || !authData.user) return jsonResponse({ error: "Invalid session." }, 401);
  const { data: book, error } = await admin.from("read_books").select("cover_path")
    .eq("id", bookId).eq("status", "published").maybeSingle();
  if (error) return jsonResponse({ error: "Unable to load book cover." }, 500);
  if (!book?.cover_path) return jsonResponse({ error: "No cover is set for this book." }, 404);
  const { data: signed, error: signedError } = await admin.storage.from("read-books").createSignedUrl(book.cover_path, 300);
  if (signedError || !signed?.signedUrl) return jsonResponse({ error: "Unable to create cover preview." }, 500);
  return jsonResponse({ signed_url: signed.signedUrl, expires_in: 300 });
});

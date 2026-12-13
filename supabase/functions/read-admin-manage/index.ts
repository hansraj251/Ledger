import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

const isUuid = (value: string) => /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
const safeSegment = (value: string) =>
  value.length > 0 &&
  value !== "." &&
  value !== ".." &&
  !/[\/\\\u0000-\u001F\u007F]/.test(value);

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
  if (authError || !authData.user) return jsonResponse({ error: "Invalid session. Please sign in again." }, 401);

  const { data: adminRow, error: adminError } = await admin.from("property_admins")
    .select("user_id").eq("user_id", authData.user.id).eq("is_active", true).maybeSingle();
  if (adminError || !adminRow) return jsonResponse({ error: "Administrator access required." }, 403);

  let body: Record<string, unknown>;
  try { body = await req.json(); } catch { return jsonResponse({ error: "Invalid request body." }, 400); }
  const action = String(body.action ?? "");
  const bucket = admin.storage.from("read-books");

  async function objectExists(path: string): Promise<boolean> {
    const slash = path.lastIndexOf("/");
    if (slash <= 0) return false;
    const folder = path.slice(0, slash);
    const name = path.slice(slash + 1);
    const { data, error } = await bucket.list(folder, { search: name, limit: 100 });
    return !error && !!data?.some((item) => item.name === name && item.id !== null);
  }

  if (action === "list_assets") {
    type Asset = { path: string; name: string; kind: "full" | "sample" };
    const assets: Asset[] = [];
    const covers: { path: string; name: string }[] = [];
    const pageSize = 100;

    async function walk(folder: string, root: "books" | "covers", depth = 0): Promise<void> {
      if (depth > 8) throw new Error(`Storage folder nesting is too deep: ${folder}`);
      for (let offset = 0; ; offset += pageSize) {
        const { data, error } = await bucket.list(folder, {
          limit: pageSize, offset, sortBy: { column: "name", order: "asc" },
        });
        if (error) throw new Error(`Unable to list ${folder}: ${error.message}`);
        const entries = data ?? [];
        for (const item of entries) {
          if (!safeSegment(item.name)) continue;
          const path = `${folder}/${item.name}`;
          const isDirectory = item.id === null && item.metadata === null;
          if (isDirectory) {
            await walk(path, root, depth + 1);
          } else if (root === "books" && item.name.toLowerCase().endsWith(".epub")) {
            const lower = item.name.toLowerCase();
            const kind = lower.includes("sample") || lower.includes("preview") ? "sample" : "full";
            assets.push({ path, name: path.slice("books/".length), kind });
          } else if (root === "covers" && /\.(jpg|jpeg|png|webp)$/i.test(item.name)) {
            covers.push({ path, name: path.slice("covers/".length) });
          }
        }
        if (entries.length < pageSize) break;
      }
    }

    try {
      await walk("books", "books");
      await walk("covers", "covers");
    } catch (error) {
      return jsonResponse({
        error: "Unable to list Read Storage files.",
        details: error instanceof Error ? error.message : String(error),
      }, 500);
    }
    assets.sort((a, b) => a.name.localeCompare(b.name));
    covers.sort((a, b) => a.name.localeCompare(b.name));
    return jsonResponse({ assets, covers, diagnostics: { epub_count: assets.length, cover_count: covers.length } });
  }

  if (action === "list_books") {
    const { data, error } = await admin.from("read_books")
      .select("id,title,author,description,category,language,cover_path,full_epub_path,sample_epub_path,status,display_order,content_version,created_at,updated_at,published_at")
      .order("display_order", { ascending: true }).order("created_at", { ascending: false });
    if (error) return jsonResponse({ error: "Unable to load admin book list.", details: error.message }, 500);
    return jsonResponse({ books: data ?? [] });
  }

  if (action === "create_cover_upload") {
    const extension = String(body.extension ?? "jpg").toLowerCase();
    if (!["jpg", "jpeg", "png", "webp"].includes(extension)) return jsonResponse({ error: "Unsupported cover image type." }, 400);
    const path = `covers/${crypto.randomUUID()}.${extension}`;
    const { data, error } = await bucket.createSignedUploadUrl(path, { upsert: false });
    if (error || !data?.signedUrl) return jsonResponse({ error: "Unable to create cover upload URL.", details: error?.message }, 500);
    return jsonResponse({ path, signed_url: data.signedUrl });
  }

  if (action === "save_book") {
    const bookId = body.book_id ? String(body.book_id) : null;
    const title = String(body.title ?? "").trim();
    const author = String(body.author ?? "").trim();
    const fullPath = String(body.full_epub_path ?? "").trim();
    const samplePath = String(body.sample_epub_path ?? "");
    const coverPath = body.cover_path ? String(body.cover_path) : null;
    if (!title || !author) return jsonResponse({ error: "Title and author are required." }, 400);
    if (fullPath && (!fullPath.startsWith("books/") || !fullPath.toLowerCase().endsWith(".epub"))) {
      return jsonResponse({ error: "Select a valid Full EPUB from books/ or leave it empty for a free sample-only book." }, 400);
    }
    if (!samplePath.startsWith("books/") || !samplePath.toLowerCase().endsWith(".epub")) {
      return jsonResponse({ error: "A Sample EPUB is required. Select it from books/." }, 400);
    }
    if (fullPath && fullPath === samplePath) return jsonResponse({ error: "Full and Sample EPUB must be separate files." }, 400);
    if (coverPath && (!coverPath.startsWith("covers/") || !/\.(jpg|jpeg|png|webp)$/i.test(coverPath))) {
      return jsonResponse({ error: "Invalid cover path." }, 400);
    }
    const [fullExists, sampleExists, coverExists] = await Promise.all([
      fullPath ? objectExists(fullPath) : Promise.resolve(true),
      objectExists(samplePath),
      coverPath ? objectExists(coverPath) : Promise.resolve(true),
    ]);
    if (!fullExists || !sampleExists || !coverExists) return jsonResponse({ error: "One or more selected Storage files do not exist. Refresh the list and select them again." }, 400);

    const record = {
      title, author, description: String(body.description ?? "").trim(),
      category: String(body.category ?? "General").trim() || "General",
      language: String(body.language ?? "en").trim() || "en",
      full_epub_path: fullPath || null, sample_epub_path: samplePath, cover_path: coverPath,
      updated_at: new Date().toISOString(),
    };
    if (bookId) {
      if (!isUuid(bookId)) return jsonResponse({ error: "Invalid book ID." }, 400);
      const { data, error } = await admin.from("read_books").update(record).eq("id", bookId).select("id").single();
      if (error || !data) return jsonResponse({ error: "Unable to update book.", details: error?.message }, 500);
      return jsonResponse({ book_id: data.id, message: "Book updated." });
    }
    const { data, error } = await admin.from("read_books").insert({ ...record, status: "draft", created_by: authData.user.id })
      .select("id").single();
    if (error || !data) return jsonResponse({ error: "Unable to create book.", details: error?.message }, 500);
    return jsonResponse({ book_id: data.id, message: "Draft created." });
  }

  if (action === "cover_url") {
    const path = String(body.path ?? "");
    if (!path.startsWith("covers/")) return jsonResponse({ error: "Invalid cover path." }, 400);
    const { data, error } = await bucket.createSignedUrl(path, 300);
    if (error || !data?.signedUrl) return jsonResponse({ error: "Unable to create cover preview URL." }, 500);
    return jsonResponse({ signed_url: data.signedUrl });
  }

  if (action === "publish" || action === "unpublish") {
    const bookId = String(body.book_id ?? "");
    if (!isUuid(bookId)) return jsonResponse({ error: "Invalid book ID." }, 400);
    const update: Record<string, unknown> = { status: action === "publish" ? "published" : "unpublished", updated_at: new Date().toISOString() };
    if (action === "publish") update.published_at = new Date().toISOString();
    const { data, error } = await admin.from("read_books").update(update).eq("id", bookId).select("id").single();
    if (error || !data) return jsonResponse({ error: "Unable to change publication status.", details: error?.message }, 500);
    return jsonResponse({ book_id: data.id, message: update.status });
  }

  if (action === "delete_book") {
    const bookId = String(body.book_id ?? "");
    if (!isUuid(bookId)) return jsonResponse({ error: "Invalid book ID." }, 400);
    const { error } = await admin.from("read_books").delete().eq("id", bookId);
    if (error) return jsonResponse({ error: "Unable to delete book.", details: error.message }, 500);
    return jsonResponse({ message: "Book deleted." });
  }

  return jsonResponse({ error: "Unsupported admin action." }, 400);
});

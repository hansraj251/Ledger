import { createClient } from "npm:@supabase/supabase-js@2";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY") ??
  Deno.env.get("SUPABASE_PUBLISHABLE_KEY");

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers":
    "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function response(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

const UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

async function listAllObjectPaths(
  storage: ReturnType<ReturnType<typeof createClient>["storage"]["from"]>,
  folder: string,
  depth = 0,
): Promise<string[]> {
  if (depth > 5) {
    throw new Error("Storage folder nesting limit exceeded");
  }

  const paths: string[] = [];
  const pageSize = 100;
  let offset = 0;

  while (true) {
    const { data, error } = await storage.list(folder, {
      limit: pageSize,
      offset,
      sortBy: { column: "name", order: "asc" },
    });

    if (error) throw error;

    const entries = data ?? [];

    for (const item of entries) {
      const path = `${folder}/${item.name}`;

      // Folder entries may expose null or undefined ID/metadata.
      if (item.id == null && item.metadata == null) {
        paths.push(...await listAllObjectPaths(storage, path, depth + 1));
      } else {
        paths.push(path);
      }
    }

    offset += entries.length;
    if (entries.length < pageSize) break;
  }

  return paths;
}

async function processCleanupBatch(admin: any, limit: number) {
  const { data: jobs, error: claimError } = await admin.rpc(
    "service_claim_image_cleanup",
    { p_limit: limit },
  );

  if (claimError) throw claimError;

  let completed = 0;
  let failed = 0;

  const storage = admin.storage.from("service-images");

  for (const job of jobs ?? []) {
    const listingId = String(job.listing_id);

    try {
      if (!UUID_PATTERN.test(listingId)) {
        throw new Error("Invalid listing ID in cleanup queue");
      }

      const paths = await listAllObjectPaths(storage, listingId);

      // Remove in small batches to avoid oversized Storage requests.
      for (let i = 0; i < paths.length; i += 100) {
        const batch = paths.slice(i, i + 100);
        const { error } = await storage.remove(batch);
        if (error) throw error;
      }

      const { error: completeError } = await admin.rpc(
        "service_complete_image_cleanup",
        { p_listing_id: listingId },
      );

      if (completeError) throw completeError;

      completed++;
    } catch (error) {
      failed++;

      const message = error instanceof Error ? error.message : String(error);

      const { error: retryError } = await admin.rpc(
        "service_fail_image_cleanup",
        {
          p_listing_id: listingId,
          p_error: message.slice(0, 2000),
        },
      );

      if (retryError) {
        console.error(
          "Could not release cleanup job:",
          listingId,
          retryError.message,
        );
      }

      console.error("Storage cleanup failed:", listingId, message);
    }
  }

  return {
    claimed: (jobs ?? []).length,
    completed,
    failed,
  };
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }

  if (req.method !== "POST") {
    return response({ error: "Method not allowed" }, 405);
  }

  try {
    if (!SUPABASE_URL || !SERVICE_ROLE_KEY || !ANON_KEY) {
      console.error("Required Supabase environment variables are missing");
      return response({ error: "Server configuration error" }, 500);
    }

    const authorization = req.headers.get("Authorization") ?? "";
    const match = authorization.match(/^Bearer\s+(.+)$/i);

    if (!match) {
      return response({ error: "Authentication required" }, 401);
    }

    const token = match[1];

    // Verify the caller's JWT with Supabase Auth.
    const authClient = createClient(SUPABASE_URL, ANON_KEY, {
      global: {
        headers: { Authorization: `Bearer ${token}` },
      },
      auth: {
        persistSession: false,
        autoRefreshToken: false,
        detectSessionInUrl: false,
      },
    });

    const {
      data: { user },
      error: authError,
    } = await authClient.auth.getUser(token);

    if (authError || !user) {
      return response({ error: "Invalid or expired session" }, 401);
    }

    const body = await req.json().catch(() => null);
    const businessId = body?.business_id;

    if (
      typeof businessId !== "string" ||
      !UUID_PATTERN.test(businessId)
    ) {
      return response({ error: "Valid business_id is required" }, 400);
    }

    // Service-role credentials remain exclusively on the server.
    const admin: any = createClient(SUPABASE_URL, SERVICE_ROLE_KEY, {
      auth: {
        persistSession: false,
        autoRefreshToken: false,
        detectSessionInUrl: false,
      },
    });

    // Owner ID comes from the verified JWT, never from the request body.
    const { data: deletion, error: deleteError } = await admin.rpc(
      "service_permanently_delete_business",
      {
        p_business_id: businessId,
        p_owner_user_id: user.id,
      },
    );

    if (deleteError) {
      console.error("Business deletion RPC failed:", deleteError.message);
      return response({ error: "Unable to delete business profile" }, 400);
    }

    // Make an immediate cleanup attempt. Failed jobs remain queued for retry.
    let cleanup = {
      claimed: 0,
      completed: 0,
      failed: 0,
    };

    try {
      cleanup = await processCleanupBatch(admin, 10);
    } catch (error) {
      console.error(
        "Immediate Storage cleanup attempt failed:",
        error instanceof Error ? error.message : String(error),
      );
    }

    return response({
      success: true,
      deletion,
      storage_cleanup: cleanup,
      message: "Business profile and service listings permanently deleted.",
    });
  } catch (error) {
    console.error(
      "Unexpected deletion error:",
      error instanceof Error ? error.message : String(error),
    );
    return response({ error: "Internal server error" }, 500);
  }
});

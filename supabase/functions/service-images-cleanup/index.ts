import { createClient } from "npm:@supabase/supabase-js@2";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const WORKER_SECRET = Deno.env.get("SERVICE_CLEANUP_WORKER_SECRET");

function response(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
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

      for (let i = 0; i < paths.length; i += 100) {
        const { error } = await storage.remove(paths.slice(i, i + 100));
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
  if (req.method !== "POST") {
    return response({ error: "Method not allowed" }, 405);
  }

  if (!SUPABASE_URL || !SERVICE_ROLE_KEY || !WORKER_SECRET) {
    return response({ error: "Worker is not configured" }, 503);
  }

  const suppliedSecret = req.headers.get("x-cleanup-secret");

  if (!suppliedSecret || suppliedSecret !== WORKER_SECRET) {
    return response({ error: "Unauthorized" }, 401);
  }

  try {
    const body = await req.json().catch(() => ({}));
    const requestedLimit = Number(body?.limit ?? 20);
    const limit = Number.isFinite(requestedLimit)
      ? Math.max(1, Math.min(50, Math.floor(requestedLimit)))
      : 20;

    const admin: any = createClient(SUPABASE_URL, SERVICE_ROLE_KEY, {
      auth: {
        persistSession: false,
        autoRefreshToken: false,
        detectSessionInUrl: false,
      },
    });

    const result = await processCleanupBatch(admin, limit);
    return response({ success: true, ...result });
  } catch (error) {
    console.error(
      "Cleanup worker failed:",
      error instanceof Error ? error.message : String(error),
    );
    return response({ error: "Cleanup worker failed" }, 500);
  }
});

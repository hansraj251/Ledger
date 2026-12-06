
import { createClient } from "npm:@supabase/supabase-js@2";

const BUCKET = "chat-attachments";
const BATCH_SIZE = 50;

const UUID =
  "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

const VALID_ATTACHMENT_PATH = new RegExp(
  `^${UUID}/${UUID}/${UUID}\\.pdf$`,
);

const corsHeaders = {
  "Content-Type": "application/json",
};

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") {
    return new Response(
      JSON.stringify({ error: "Method not allowed" }),
      { status: 405, headers: corsHeaders },
    );
  }

  const expectedSecret = Deno.env.get(
    "CHAT_EXPIRY_WORKER_SECRET",
  );

  const suppliedSecret = req.headers.get(
    "x-worker-secret",
  );

  if (
    !expectedSecret ||
    !suppliedSecret ||
    suppliedSecret !== expectedSecret
  ) {
    return new Response(
      JSON.stringify({ error: "Unauthorized" }),
      { status: 401, headers: corsHeaders },
    );
  }

  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const serviceRoleKey = Deno.env.get(
    "SUPABASE_SERVICE_ROLE_KEY",
  );

  if (!supabaseUrl || !serviceRoleKey) {
    return new Response(
      JSON.stringify({
        error: "Server configuration missing",
      }),
      { status: 500, headers: corsHeaders },
    );
  }

  const supabase = createClient(
    supabaseUrl,
    serviceRoleKey,
    {
      auth: {
        autoRefreshToken: false,
        persistSession: false,
      },
    },
  );

  const stats = {
    expiredMessagesDeleted: 0,
    attachmentsClaimed: 0,
    attachmentsDeleted: 0,
    alreadyReferenced: 0,
    failed: 0,
    skipped: 0,
  };

  const errors: string[] = [];

  try {
    // Step 1: Delete expired messages and queue attachment paths.
    const { data: deletedCount, error: cleanupError } =
      await supabase.rpc(
        "chat_cleanup_expired_messages",
        { p_batch_size: 500 },
      );

    if (cleanupError) {
      throw new Error(
        `Message cleanup failed: ${cleanupError.message}`,
      );
    }

    stats.expiredMessagesDeleted =
      Number(deletedCount ?? 0);

    // Step 2: Claim pending attachment paths.
    const { data: claimed, error: claimError } =
      await supabase.rpc(
        "chat_claim_expired_attachments",
        { p_batch_size: BATCH_SIZE },
      );

    if (claimError) {
      throw new Error(
        `Queue claim failed: ${claimError.message}`,
      );
    }

    const jobs = claimed ?? [];
    stats.attachmentsClaimed = jobs.length;

    // Step 3: Process claimed paths.
    for (const job of jobs) {
      const path = String(job.path ?? "");
      const token = String(job.claim_token ?? "");

      if (!path || !token) {
        stats.skipped++;
        continue;
      }

      try {
        // Revalidate path before any Storage operation.
        if (!VALID_ATTACHMENT_PATH.test(path)) {
          const { error } = await supabase.rpc(
            "chat_complete_attachment_cleanup",
            {
              p_path: path,
              p_claim_token: token,
              p_result: "failed",
              p_error: "Invalid attachment storage path",
            },
          );

          if (error) {
            errors.push("Invalid path acknowledgement failed");
          }

          stats.failed++;
          continue;
        }

        // Step 4: Check ownership of claim and active references.
        const { data: status, error: statusError } =
          await supabase.rpc(
            "chat_attachment_cleanup_status",
            {
              p_path: path,
              p_claim_token: token,
            },
          );

        if (statusError) {
          throw new Error(statusError.message);
        }

        if (status === "claim_lost") {
          stats.skipped++;
          continue;
        }

        if (status === "referenced") {
          const { error } = await supabase.rpc(
            "chat_complete_attachment_cleanup",
            {
              p_path: path,
              p_claim_token: token,
              p_result: "referenced",
              p_error: null,
            },
          );

          if (error) {
            throw new Error(error.message);
          }

          stats.alreadyReferenced++;
          continue;
        }

        if (status !== "safe") {
          throw new Error(
            `Attachment safety check: ${status}`,
          );
        }

        // Step 5: Permanently remove PDF from private Storage.
        const { error: storageError } =
          await supabase.storage
            .from(BUCKET)
            .remove([path]);

        if (storageError) {
          throw new Error(storageError.message);
        }

        // Step 6: Acknowledge successful deletion.
        const { data: completed, error: completeError } =
          await supabase.rpc(
            "chat_complete_attachment_cleanup",
            {
              p_path: path,
              p_claim_token: token,
              p_result: "deleted",
              p_error: null,
            },
          );

        if (completeError || !completed) {
          throw new Error(
            completeError?.message ??
              "Deletion acknowledgement failed",
          );
        }

        stats.attachmentsDeleted++;

      } catch (itemError) {
        stats.failed++;

        const message =
          itemError instanceof Error
            ? itemError.message
            : String(itemError);

        errors.push(message.slice(0, 300));

        // Preserve queue entry and schedule retry.
        await supabase.rpc(
          "chat_complete_attachment_cleanup",
          {
            p_path: path,
            p_claim_token: token,
            p_result: "failed",
            p_error: message.slice(0, 1000),
          },
        );
      }
    }

    return new Response(
      JSON.stringify({
        success: true,
        stats,
        errors,
      }),
      {
        status: 200,
        headers: corsHeaders,
      },
    );

  } catch (error) {
    const message =
      error instanceof Error
        ? error.message
        : String(error);

    return new Response(
      JSON.stringify({
        success: false,
        error: message,
        stats,
      }),
      {
        status: 500,
        headers: corsHeaders,
      },
    );
  }
});

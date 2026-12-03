import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const cronSecret = Deno.env.get("CHAT_EXPIRY_CRON_SECRET") ?? "";

Deno.serve(async (request: Request) => {
  if (request.method !== "POST") {
    return new Response("Method not allowed", { status: 405 });
  }

  if (!cronSecret || request.headers.get("x-chat-expiry-secret") !== cronSecret) {
    return new Response("Unauthorized", { status: 401 });
  }

  if (!supabaseUrl || !serviceRoleKey) {
    return Response.json({ error: "Supabase service configuration is missing" }, { status: 500 });
  }

  const admin = createClient(supabaseUrl, serviceRoleKey, {
    auth: { persistSession: false, autoRefreshToken: false },
  });

  let deletedMessages = 0;
  for (let batch = 0; batch < 5; batch += 1) {
    const { data, error } = await admin.rpc("chat_cleanup_expired_messages", {
      p_batch_size: 500,
    });
    if (error) {
      return Response.json({ error: error.message, deletedMessages }, { status: 500 });
    }
    const deleted = Number(data ?? 0);
    deletedMessages += deleted;
    if (deleted < 500) break;
  }

  // Remove storage objects only after the message rows have been permanently deleted.
  // A path still referenced by any message is deliberately retained.
  const { data: queued, error: queueError } = await admin
    .from("chat_expired_attachment_cleanup")
    .select("path")
    .order("queued_at", { ascending: true })
    .limit(200);

  if (queueError) {
    return Response.json({ deletedMessages, storageError: queueError.message }, { status: 500 });
  }

  const paths = (queued ?? []).map((row: { path: string }) => row.path).filter(Boolean);
  let removedAttachments = 0;

  if (paths.length > 0) {
    const { data: referencedRows, error: referenceError } = await admin
      .from("chat_messages")
      .select("attachment_path")
      .in("attachment_path", paths);

    if (referenceError) {
      return Response.json({ deletedMessages, storageError: referenceError.message }, { status: 500 });
    }

    const referenced = new Set(
      (referencedRows ?? []).map((row: { attachment_path: string | null }) => row.attachment_path).filter(Boolean),
    );
    const safeToRemove = paths.filter((path) => !referenced.has(path));
    const stillReferenced = paths.filter((path) => referenced.has(path));

    if (stillReferenced.length > 0) {
      // A shared object must not be removed while any live message still points to it.
      const { error } = await admin
        .from("chat_expired_attachment_cleanup")
        .delete()
        .in("path", stillReferenced);
      if (error) {
        return Response.json({ deletedMessages, storageError: error.message }, { status: 500 });
      }
    }

    if (safeToRemove.length > 0) {
      const { error: storageError } = await admin.storage
        .from("chat-attachments")
        .remove(safeToRemove);

      if (storageError) {
        return Response.json({
          deletedMessages,
          removedAttachments,
          storageError: storageError.message,
        }, { status: 500 });
      }

      const { error: queueDeleteError } = await admin
        .from("chat_expired_attachment_cleanup")
        .delete()
        .in("path", safeToRemove);

      if (queueDeleteError) {
        return Response.json({
          deletedMessages,
          removedAttachments,
          storageError: queueDeleteError.message,
        }, { status: 500 });
      }
      removedAttachments = safeToRemove.length;
    }
  }

  return Response.json({ deletedMessages, removedAttachments });
});

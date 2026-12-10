import { createClient } from "npm:@supabase/supabase-js@2";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;

const FCM_PROJECT_ID = Deno.env.get("FCM_PROJECT_ID")!;
const FCM_CLIENT_EMAIL = Deno.env.get("FCM_CLIENT_EMAIL")!;
const FCM_PRIVATE_KEY = Deno.env.get("FCM_PRIVATE_KEY")!;
const WORKER_SECRET = Deno.env.get("NOTIFICATION_WORKER_SECRET")!;

const PARENT_LEASE_HEARTBEAT_MS = 60_000;
const DEVICE_LEASE_HEARTBEAT_MS = 60_000;
const FCM_REQUEST_TIMEOUT_MS = 30_000;
const PARENT_BATCH_SIZE = 2;
const PARENT_CONCURRENCY = 2;
const DEVICE_BATCH_SIZE = 9;
const DEVICE_CONCURRENCY = 3;

const supabase = createClient(SUPABASE_URL, SERVICE_ROLE_KEY);

type QueueName =
  | "notification_outbox"
  | "supplier_notification_outbox"
  | "online_party_notification_outbox"
  | "chat_notification_outbox"
  | "property_notification_outbox"
  | "service_notification_outbox";

type NotificationEvent = {
  id: string;
  recipient_user_id: string;
  title: string;
  body: string;
  data: Record<string, unknown> | null;
  attempts: number;
  parent_claim_token: string;
};

type DeviceDelivery = {
  delivery_id: string;
  device_id: string;
  fcm_token: string;
  attempts: number;
  claim_token: string;
};

type FcmResult = {
  success: boolean;
  invalidToken: boolean;
  httpStatus: number;
  messageName: string | null;
  error: string | null;
};

function base64Url(bytes: Uint8Array): string {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);

  return btoa(binary)
    .replace(/=/g, "")
    .replace(/\+/g, "-")
    .replace(/\//g, "_");
}

function encodeJson(value: unknown): string {
  return base64Url(new TextEncoder().encode(JSON.stringify(value)));
}

async function getGoogleAccessToken(): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  const header = encodeJson({ alg: "RS256", typ: "JWT" });
  const claim = encodeJson({
    iss: FCM_CLIENT_EMAIL,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600,
  });
  const unsignedToken = `${header}.${claim}`;

  const pem = FCM_PRIVATE_KEY
    .replace(/\\n/g, "\n")
    .replace("-----BEGIN PRIVATE KEY-----", "")
    .replace("-----END PRIVATE KEY-----", "")
    .replace(/\s/g, "");

  const binaryKey = Uint8Array.from(atob(pem), (c) => c.charCodeAt(0));
  const privateKey = await crypto.subtle.importKey(
    "pkcs8",
    binaryKey.buffer,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );

  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    privateKey,
    new TextEncoder().encode(unsignedToken),
  );
  const jwt = `${unsignedToken}.${base64Url(new Uint8Array(signature))}`;

  const controller = new AbortController();
  const timeout = setTimeout(
    () => controller.abort("Google OAuth request timed out"),
    FCM_REQUEST_TIMEOUT_MS,
  );

  try {
    const response = await fetch("https://oauth2.googleapis.com/token", {
      method: "POST",
      signal: controller.signal,
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({
        grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
        assertion: jwt,
      }),
    });

    const result = await response.json().catch(() => ({}));
    if (!response.ok || !result.access_token) {
      throw new Error(`Google OAuth failed: ${JSON.stringify(result)}`);
    }
    return result.access_token as string;
  } finally {
    clearTimeout(timeout);
  }
}

async function sendFcm(
  accessToken: string,
  token: string,
  title: string,
  body: string,
  data: Record<string, string>,
  signal: AbortSignal,
): Promise<FcmResult> {
  const response = await fetch(
    `https://fcm.googleapis.com/v1/projects/${FCM_PROJECT_ID}/messages:send`,
    {
      method: "POST",
      signal,
      headers: {
        Authorization: `Bearer ${accessToken}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        message: {
          token,
          data: { ...data, title, body },
          android: { priority: "high" },
        },
      }),
    },
  );

  const result = await response.json().catch(() => ({}));
  if (!response.ok) {
    const errorCode = result?.error?.details?.find(
      (item: any) => item["@type"]?.includes("FcmError"),
    )?.errorCode;

    return {
      success: false,
      invalidToken: errorCode === "UNREGISTERED",
      httpStatus: response.status,
      messageName: result?.name ?? null,
      error: JSON.stringify(result),
    };
  }

  return {
    success: true,
    invalidToken: false,
    httpStatus: response.status,
    messageName: result?.name ?? null,
    error: null,
  };
}

function toFcmData(
  input: Record<string, unknown> | null,
): Record<string, string> {
  return Object.fromEntries(
    Object.entries(input ?? {}).map(([key, value]) => [
      key,
      value == null
        ? ""
        : typeof value === "object"
        ? JSON.stringify(value)
        : String(value),
    ]),
  );
}

async function forEachConcurrent<T>(
  items: T[],
  concurrency: number,
  action: (item: T) => Promise<void>,
): Promise<void> {
  let nextIndex = 0;
  let firstError: unknown = null;
  const workerCount = Math.min(Math.max(1, concurrency), items.length);

  await Promise.all(
    Array.from({ length: workerCount }, async () => {
      while (true) {
        const index = nextIndex++;
        if (index >= items.length) return;
        try {
          await action(items[index]);
        } catch (error) {
          firstError ??= error;
        }
      }
    }),
  );

  if (firstError) throw firstError;
}

async function deliverOneDevice(
  accessToken: string,
  event: NotificationEvent,
  tableName: QueueName,
  delivery: DeviceDelivery,
  parentSignal: AbortSignal,
): Promise<void> {
  const controller = new AbortController();
  let ownershipLost = false;
  let heartbeatInFlight: Promise<void> | null = null;

  const abortFromParent = () => controller.abort("Parent claim lost");
  if (parentSignal.aborted) {
    abortFromParent();
  } else {
    parentSignal.addEventListener("abort", abortFromParent, { once: true });
  }

  const heartbeatTimer = setInterval(() => {
    if (heartbeatInFlight || ownershipLost || parentSignal.aborted) return;

    heartbeatInFlight = (async () => {
      const { data: renewed, error } = await supabase.rpc(
        "renew_notification_device_delivery_claim",
        {
          p_delivery_id: delivery.delivery_id,
          p_claim_token: delivery.claim_token,
        },
      );

      if (error || renewed !== true) {
        ownershipLost = true;
        controller.abort("Device claim lost");
        console.error(
          `[FCM] Device lease renewal failed table=${tableName} ` +
          `eventId=${event.id} deviceId=${delivery.device_id} ` +
          `error=${error?.message ?? "claim lost"}`,
        );
      }
    })().finally(() => {
      heartbeatInFlight = null;
    });
  }, DEVICE_LEASE_HEARTBEAT_MS);

  const requestTimeout = setTimeout(
    () => controller.abort("FCM request timed out after 30 seconds"),
    FCM_REQUEST_TIMEOUT_MS,
  );

  try {
    let result: FcmResult;

    try {
      result = await sendFcm(
        accessToken,
        delivery.fcm_token,
        event.title,
        event.body,
        toFcmData(event.data),
        controller.signal,
      );
    } catch (error) {
      result = {
        success: false,
        invalidToken: false,
        httpStatus: 0,
        messageName: null,
        error: String(error),
      };
    }

    if (parentSignal.aborted || ownershipLost) {
      console.log(
        `[FCM] Result ignored after claim loss table=${tableName} ` +
        `eventId=${event.id} deviceId=${delivery.device_id}`,
      );
      return;
    }

    console.log(
      `[FCM] table=${tableName} eventId=${event.id} ` +
      `deviceId=${delivery.device_id} attempt=${delivery.attempts} ` +
      `httpStatus=${result.httpStatus} success=${result.success} ` +
      `invalidToken=${result.invalidToken} error=${result.error ?? "none"}`,
    );

    const { data: completed, error: completionError } = await supabase.rpc(
      "complete_notification_device_delivery",
      {
        p_delivery_id: delivery.delivery_id,
        p_claim_token: delivery.claim_token,
        p_success: result.success,
        p_invalid_token: result.invalidToken,
        p_error: result.error,
      },
    );

    if (completionError) throw completionError;

    if (completed !== true) {
      console.log(
        `[FCM] Device completion rejected because claim changed ` +
        `table=${tableName} eventId=${event.id} ` +
        `deviceId=${delivery.device_id}`,
      );
    }
  } finally {
    clearTimeout(requestTimeout);
    clearInterval(heartbeatTimer);
    parentSignal.removeEventListener("abort", abortFromParent);
    if (heartbeatInFlight) await heartbeatInFlight;
  }
}

async function deliverToUser(
  accessToken: string,
  event: NotificationEvent,
  tableName: QueueName,
): Promise<string> {
  const parentController = new AbortController();
  let parentOwnershipLost = false;
  let parentHeartbeatInFlight: Promise<void> | null = null;

  const parentHeartbeatTimer = setInterval(() => {
    if (parentHeartbeatInFlight || parentOwnershipLost) return;

    parentHeartbeatInFlight = (async () => {
      const { data: renewed, error } = await supabase.rpc(
        "renew_notification_parent_claim",
        {
          p_source_table: tableName,
          p_event_id: event.id,
          p_claim_token: event.parent_claim_token,
        },
      );

      if (error || renewed !== true) {
        parentOwnershipLost = true;
        parentController.abort("Parent claim lost");
        console.error(
          `[FCM] Parent lease renewal failed table=${tableName} ` +
          `eventId=${event.id} error=${error?.message ?? "claim lost"}`,
        );
      }
    })().finally(() => {
      parentHeartbeatInFlight = null;
    });
  }, PARENT_LEASE_HEARTBEAT_MS);

  try {
    const { error: seedError } = await supabase.rpc(
      "seed_notification_device_deliveries",
      {
        p_source_table: tableName,
        p_event_id: event.id,
        p_recipient_user_id: event.recipient_user_id,
      },
    );
    if (seedError) throw seedError;

    // Process one bounded device batch per parent claim. Remaining
    // pending devices are scheduled by finalize_notification_parent,
    // avoiding an Edge Function invocation that runs for too long.
    const { data: deliveriesData, error: claimError } = await supabase.rpc(
      "claim_notification_device_deliveries",
      {
        p_source_table: tableName,
        p_event_id: event.id,
        p_batch_size: DEVICE_BATCH_SIZE,
      },
    );

    if (claimError) throw claimError;

    const deliveries = (deliveriesData ?? []) as DeviceDelivery[];
    await forEachConcurrent(
      deliveries,
      DEVICE_CONCURRENCY,
      async (delivery) => {
        if (parentOwnershipLost) return;
        await deliverOneDevice(
          accessToken,
          event,
          tableName,
          delivery,
          parentController.signal,
        );
      },
    );

    if (parentOwnershipLost) {
      return "claim_lost";
    }

    const { data: finalized, error: finalizeError } = await supabase.rpc(
      "finalize_notification_parent",
      {
        p_source_table: tableName,
        p_event_id: event.id,
        p_claim_token: event.parent_claim_token,
      },
    );

    if (finalizeError) throw finalizeError;

    if (!finalized?.updated) {
      console.log(
        `[FCM] Parent finalization rejected table=${tableName} eventId=${event.id}`,
      );
      return "claim_lost";
    }

    return finalized.status as string;
  } finally {
    clearInterval(parentHeartbeatTimer);
    if (parentHeartbeatInFlight) await parentHeartbeatInFlight;
  }
}

async function processQueue(
  rpcName: string,
  tableName: QueueName,
  accessToken: string,
) {
  const { data: events, error } = await supabase.rpc(rpcName, {
    p_batch_size: PARENT_BATCH_SIZE,
  });

  if (error) throw error;

  let sent = 0;
  let failed = 0;
  let pending = 0;
  let claimLost = 0;

  const normalizedEvents = ((events ?? []) as Array<
    NotificationEvent & { claim_token?: string }
  >).map((event) => ({
    ...event,
    parent_claim_token: event.parent_claim_token ?? event.claim_token ?? "",
  }));

  await forEachConcurrent(
    normalizedEvents,
    PARENT_CONCURRENCY,
    async (event) => {
      try {
        const status = await deliverToUser(accessToken, event, tableName);
        if (status === "sent") sent++;
        else if (status === "failed") failed++;
        else if (status === "pending") pending++;
        else claimLost++;
      } catch (error) {
        claimLost++;
        console.error(
          `[FCM] Event processing deferred table=${tableName} ` +
          `eventId=${event.id} error=${String(error)}`,
        );
      }
    },
  );

  return {
    processed: events?.length ?? 0,
    sent,
    failed,
    pending,
    claimLost,
  };
}

Deno.serve(async (req) => {
  if (req.method !== "POST") {
    return new Response("Method not allowed", { status: 405 });
  }

  if (
    !WORKER_SECRET ||
    req.headers.get("x-worker-secret") !== WORKER_SECRET
  ) {
    return new Response("Unauthorized", { status: 401 });
  }

  try {
    const accessToken = await getGoogleAccessToken();

    const [
      chat,
      group,
      supplier,
      onlineParty,
      property,
      service,
    ] = await Promise.all([
      processQueue(
        "claim_chat_notifications",
        "chat_notification_outbox",
        accessToken,
      ),
      processQueue(
        "claim_group_notifications",
        "notification_outbox",
        accessToken,
      ),
      processQueue(
        "claim_supplier_notifications",
        "supplier_notification_outbox",
        accessToken,
      ),
      processQueue(
        "claim_online_party_notifications",
        "online_party_notification_outbox",
        accessToken,
      ),
      processQueue(
        "claim_property_notifications",
        "property_notification_outbox",
        accessToken,
      ),
      processQueue(
        "claim_service_notifications",
        "service_notification_outbox",
        accessToken,
      ),
    ]);

    return Response.json({
      success: true,
      group,
      supplier,
      onlineParty,
      chat,
      property,
      service,
    });
  } catch (error) {
    console.error("Notification worker error:", error);
    return Response.json(
      { success: false, error: String(error) },
      { status: 500 },
    );
  }
});

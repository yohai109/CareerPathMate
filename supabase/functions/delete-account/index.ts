import {
  MAX_FRESH_AUTH_MS,
  isFreshAuthentication,
  parseRequest,
  receiptProvesDeletion,
} from "./logic.mjs";

/**
 * Trusted account deletion edge function (#70).
 *
 * The Android client never holds a service-role credential. It sends only its own
 * short-lived access token and a stable per-account request id. This function verifies
 * the caller, requires recent authentication, marks the account closing through a
 * service-role-only RPC, purges account-owned rows, then deletes the Auth identity.
 *
 * Required function secrets (set with `supabase secrets set`, never committed):
 *   SUPABASE_URL
 *   SUPABASE_ANON_KEY
 *   SUPABASE_SERVICE_ROLE_KEY
 */

const SUPABASE_URL = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
const SUPABASE_ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
const SUPABASE_SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";

const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function jsonResponse(status: number, body: Record<string, unknown>) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      ...CORS_HEADERS,
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
    },
  });
}

function fail(status: number, code: string) {
  return jsonResponse(status, { error: code });
}

function serviceHeaders(): HeadersInit {
  return {
    apikey: SUPABASE_SERVICE_ROLE_KEY,
    Authorization: `Bearer ${SUPABASE_SERVICE_ROLE_KEY}`,
    "Content-Type": "application/json",
  };
}

async function callServiceRpc(name: string, body: Record<string, unknown>) {
  const response = await fetch(`${SUPABASE_URL}/rest/v1/rpc/${name}`, {
    method: "POST",
    headers: serviceHeaders(),
    body: JSON.stringify(body),
  });
  const text = await response.text();
  const parsed = text.length > 0 ? JSON.parse(text) : null;
  if (!response.ok) {
    const message =
      parsed && typeof parsed === "object" && typeof parsed.message === "string"
        ? parsed.message
        : `rpc_${response.status}`;
    throw new Error(message);
  }
  return parsed ?? {};
}

async function loadCaller(authorization: string | null) {
  if (!authorization || !authorization.startsWith("Bearer ")) return null;
  const response = await fetch(`${SUPABASE_URL}/auth/v1/user`, {
    headers: {
      apikey: SUPABASE_ANON_KEY,
      Authorization: authorization,
    },
  });
  if (!response.ok) return null;
  const user = await response.json();
  if (!user || typeof user.id !== "string") return null;
  return user;
}

async function readReceipt(requestId: string) {
  const receipt = await callServiceRpc("service_get_account_deletion_status", {
    p_request_id: requestId,
  });
  return {
    status: typeof receipt.status === "string" ? receipt.status : "unknown",
    authDeleted: receipt.auth_deleted === true,
  };
}

async function deleteAuthIdentity(userId: string) {
  const response = await fetch(
    `${SUPABASE_URL}/auth/v1/admin/users/${encodeURIComponent(userId)}`,
    {
      method: "DELETE",
      headers: serviceHeaders(),
    },
  );
  // 404 means a previous attempt already removed the identity.
  return response.ok || response.status === 404;
}

Deno.serve(async (request: Request) => {
  if (request.method === "OPTIONS") {
    return new Response(null, { status: 204, headers: CORS_HEADERS });
  }
  if (request.method !== "POST") {
    return fail(405, "method_not_allowed");
  }
  if (!SUPABASE_URL || !SUPABASE_ANON_KEY || !SUPABASE_SERVICE_ROLE_KEY) {
    // Deliberately terse: configuration errors must not reveal secret names or values.
    return fail(503, "deletion_not_configured");
  }

  let rawBody: unknown;
  try {
    rawBody = await request.json();
  } catch {
    return fail(400, "invalid_json");
  }

  const parsed = parseRequest(rawBody);
  if (!parsed.ok) return fail(400, parsed.error);

  if (parsed.action === "status") {
    try {
      const receipt = await readReceipt(parsed.requestId);
      return jsonResponse(200, {
        status: receiptProvesDeletion(receipt.status, receipt.authDeleted)
          ? "completed"
          : receipt.status,
      });
    } catch {
      return fail(503, "status_unavailable");
    }
  }

  const authorization = request.headers.get("Authorization");
  const user = await loadCaller(authorization);
  if (!user) {
    // The client treats this as "maybe already deleted" and performs a status read.
    return fail(401, "session_expired");
  }
  if (!isFreshAuthentication(user.last_sign_in_at, Date.now(), MAX_FRESH_AUTH_MS)) {
    return fail(403, "reauthentication_required");
  }

  const userId = user.id as string;
  try {
    const begun = await callServiceRpc("service_begin_account_deletion", {
      p_request_id: parsed.requestId,
      p_owner_id: userId,
    });
    if (receiptProvesDeletion(begun.status, false)) {
      return jsonResponse(200, { status: "completed" });
    }

    await callServiceRpc("service_purge_account_data", {
      p_owner_id: userId,
    });

    const identityDeleted = await deleteAuthIdentity(userId);
    if (!identityDeleted) {
      await callServiceRpc("service_finish_account_deletion", {
        p_request_id: parsed.requestId,
        p_owner_id: userId,
        p_error_code: "auth_delete_failed",
      });
      return fail(502, "auth_delete_failed");
    }

    try {
      await callServiceRpc("service_finish_account_deletion", {
        p_request_id: parsed.requestId,
        p_owner_id: userId,
        p_error_code: null,
      });
    } catch {
      // The Auth identity is already gone. A later capability status read uses
      // the surviving receipt plus auth_deleted=true to finalize safely.
    }

    return jsonResponse(200, { status: "completed" });
  } catch {
    try {
      await callServiceRpc("service_finish_account_deletion", {
        p_request_id: parsed.requestId,
        p_owner_id: userId,
        p_error_code: "deletion_failed",
      });
    } catch {
      // Keep the original failure response; the closing state still blocks writes
      // and the client can safely retry with the same request id.
    }
    return fail(500, "deletion_failed");
  }
});

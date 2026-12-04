/**
 * Pure helpers shared by the delete-account edge function and its Node tests.
 * Keeping them dependency-free makes the retry and fresh-authentication rules
 * testable without a hosted Supabase project.
 */

export const MAX_FRESH_AUTH_MS = 10 * 60 * 1000;

const UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

const CLIENT_ACTIONS = new Set(["delete", "status"]);

export function isValidRequestId(value) {
  return typeof value === "string" && UUID_PATTERN.test(value);
}

export function isValidAction(value) {
  return typeof value === "string" && CLIENT_ACTIONS.has(value);
}

/**
 * Normalize a JSON body into the only request shapes the function accepts.
 * @returns {{ok: true, action: string, requestId: string} | {ok: false, error: string}}
 */
export function parseRequest(body) {
  if (body === null || typeof body !== "object" || Array.isArray(body)) {
    return { ok: false, error: "invalid_body" };
  }

  const action = body.action ?? "delete";
  if (!isValidAction(action)) {
    return { ok: false, error: "invalid_action" };
  }

  if (!isValidRequestId(body.requestId)) {
    return { ok: false, error: "invalid_request_id" };
  }

  return { ok: true, action, requestId: body.requestId.toLowerCase() };
}

export function parseTimestampMillis(value) {
  if (typeof value !== "string" || value.length === 0) return null;
  const parsed = Date.parse(value);
  return Number.isFinite(parsed) ? parsed : null;
}

/**
 * The server checks when the caller last actually signed in. A refreshed token
 * is not proof of user presence, so the Android client reauthenticates with the
 * current password immediately before calling the trusted delete function.
 */
export function isFreshAuthentication(lastSignInAt, nowMillis, maxAgeMs = MAX_FRESH_AUTH_MS) {
  const signedInAt = parseTimestampMillis(lastSignInAt);
  if (signedInAt === null) return false;
  if (!Number.isFinite(nowMillis) || !Number.isFinite(maxAgeMs) || maxAgeMs <= 0) {
    return false;
  }
  const age = nowMillis - signedInAt;
  return age >= -60_000 && age <= maxAgeMs;
}

export function normalizeStatus(value) {
  const allowed = new Set(["closing", "purging", "completed", "failed", "not_found"]);
  return typeof value === "string" && allowed.has(value) ? value : "unknown";
}

export function isCompletedStatus(value) {
  return normalizeStatus(value) === "completed";
}

/**
 * A status read is allowed to finish local cleanup only when the terminal receipt
 * says completed, or when the trusted function can prove the Auth identity no
 * longer exists. The latter covers a crash after Auth deletion but before the
 * receipt update.
 */
export function receiptProvesDeletion(status, authDeleted) {
  return isCompletedStatus(status) || authDeleted === true;
}

/**
 * "closing"/"purging" means the server path has not finished and must be retried.
 */
export function shouldFinalizeLocalCleanup(status, authDeleted = false) {
  return receiptProvesDeletion(status, authDeleted);
}

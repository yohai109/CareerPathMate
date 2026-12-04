import test from "node:test";
import assert from "node:assert/strict";

import {
  MAX_FRESH_AUTH_MS,
  isFreshAuthentication,
  isValidRequestId,
  parseRequest,
  receiptProvesDeletion,
  shouldFinalizeLocalCleanup,
} from "../logic.mjs";

const VALID_ID = "11111111-1111-4111-8111-111111111111";

test("accepts only canonical request ids", () => {
  assert.equal(isValidRequestId(VALID_ID), true);
  assert.equal(isValidRequestId(VALID_ID.toUpperCase()), true);
  assert.equal(isValidRequestId("not-a-uuid"), false);
  assert.equal(isValidRequestId(""), false);
  assert.equal(isValidRequestId(null), false);
});

test("parses delete and status actions with a required request id", () => {
  assert.deepEqual(parseRequest({ requestId: VALID_ID }), {
    ok: true,
    action: "delete",
    requestId: VALID_ID,
  });
  assert.deepEqual(parseRequest({ action: "status", requestId: VALID_ID }), {
    ok: true,
    action: "status",
    requestId: VALID_ID,
  });
  assert.equal(parseRequest({ action: "purge", requestId: VALID_ID }).ok, false);
  assert.equal(parseRequest({ action: "delete" }).ok, false);
  assert.equal(parseRequest(null).ok, false);
  assert.equal(parseRequest([]).ok, false);
});

test("requires fresh sign-in rather than a merely refreshed token", () => {
  const now = Date.parse("2026-12-04T12:00:00Z");
  assert.equal(
    isFreshAuthentication("2026-12-04T11:55:00Z", now, MAX_FRESH_AUTH_MS),
    true,
  );
  assert.equal(
    isFreshAuthentication("2026-12-04T11:00:00Z", now, MAX_FRESH_AUTH_MS),
    false,
  );
  assert.equal(isFreshAuthentication(null, now), false);
  assert.equal(isFreshAuthentication("not-a-date", now), false);
  assert.equal(isFreshAuthentication("2026-12-04T12:30:00Z", now), false);
});

test("a completed receipt or missing Auth identity proves deletion", () => {
  assert.equal(receiptProvesDeletion("completed", false), true);
  assert.equal(receiptProvesDeletion("purging", true), true);
  assert.equal(receiptProvesDeletion("purging", false), false);
  assert.equal(receiptProvesDeletion("closing", false), false);
  assert.equal(receiptProvesDeletion("not_found", false), false);
});

test("local cleanup only happens after proof of deletion", () => {
  assert.equal(shouldFinalizeLocalCleanup("completed", false), true);
  assert.equal(shouldFinalizeLocalCleanup("purging", true), true);
  assert.equal(shouldFinalizeLocalCleanup("purging", false), false);
  assert.equal(shouldFinalizeLocalCleanup("failed", false), false);
});

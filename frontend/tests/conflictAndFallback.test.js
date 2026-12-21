import assert from "node:assert/strict";
import { test } from "node:test";
import {
  detectAiDegradedState,
  parseConflictError,
} from "../src/utils/conflictAndFallback.js";

test("parseConflictError identifies HTTP 409 STALE_DOSSIER_VERSION as version conflict", () => {
  const res = parseConflictError({
    response: {
      status: 409,
      data: {
        code: "STALE_DOSSIER_VERSION",
        detail: "Expected version 1 but current is 2",
      },
    },
  });
  assert.equal(res.isConflict, true);
  assert.equal(res.isVersionConflict, true);
  assert.equal(res.code, "STALE_DOSSIER_VERSION");
  assert.match(res.message, /phiên bản mới/i);
});

test("parseConflictError distinguishes DOSSIER_NOT_ELIGIBLE from version conflict", () => {
  const res = parseConflictError({
    response: {
      status: 409,
      data: {
        code: "DOSSIER_NOT_ELIGIBLE",
        detail: "Missing verified fields",
      },
    },
  });
  assert.equal(res.isConflict, true);
  assert.equal(res.isVersionConflict, false);
  assert.equal(res.code, "DOSSIER_NOT_ELIGIBLE");
});

test("parseConflictError ignores non-409 errors", () => {
  const res = parseConflictError({
    response: { status: 403, data: { code: "FORBIDDEN", detail: "Access denied" } },
  });
  assert.equal(res.isConflict, false);
});

test("detectAiDegradedState triggers when PENDING exceeds timeout threshold", () => {
  const state = detectAiDegradedState({
    dossier: { documents: [{ fileId: "f1", status: "PENDING" }] },
    pendingElapsedSeconds: 30,
  });
  assert.equal(state.isDegraded, true);
  assert.equal(state.autoDetected, true);
});

test("detectAiDegradedState triggers on 503 extraction service outage", () => {
  const state = detectAiDegradedState({
    dossier: { documents: [{ fileId: "f1", status: "VALID" }] },
    fieldsError: { response: { status: 503 } },
  });
  assert.equal(state.isDegraded, true);
  assert.equal(state.autoDetected, true);
});

test("detectAiDegradedState stays false when AI results are healthy", () => {
  const state = detectAiDegradedState({
    dossier: { documents: [{ fileId: "f1", status: "VALID", reason: "Đạt yêu cầu" }] },
    pendingElapsedSeconds: 0,
  });
  assert.equal(state.isDegraded, false);
});

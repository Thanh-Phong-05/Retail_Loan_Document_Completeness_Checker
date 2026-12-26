import assert from "node:assert/strict";
import { test } from "node:test";
import {
  detectAiDegradedState,
  getQuarantinedItems,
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

test("parseConflictError distinguishes UNVERIFIED_FIELDS_REMAINING from version conflict when sealing", () => {
  const res = parseConflictError({
    response: {
      status: 409,
      data: {
        code: "UNVERIFIED_FIELDS_REMAINING",
        detail: "2 extracted fields are still unverified",
      },
    },
  });
  assert.equal(res.isConflict, true);
  assert.equal(res.isVersionConflict, false);
  assert.equal(res.code, "UNVERIFIED_FIELDS_REMAINING");
  assert.doesNotMatch(res.headline, /Xung đột phiên bản/i);
  assert.match(res.message, /xác minh/i);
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

test("getQuarantinedItems detects QUARANTINED items in dossier.inventory", () => {
  const dossier = {
    documents: [{ fileId: "f1", status: "PENDING" }],
    inventory: {
      batchId: "b1",
      declaredCount: 2,
      receivedCount: 1,
      items: [
        { clientFileId: "c1", state: "RECEIVED", reasonCode: null },
        { clientFileId: "c2", state: "QUARANTINED", reasonCode: "ENCRYPTED_PDF" },
      ],
    },
  };
  const info = getQuarantinedItems(dossier);
  assert.equal(info.hasQuarantined, true);
  assert.equal(info.count, 1);
  assert.equal(info.items[0].reasonCode, "ENCRYPTED_PDF");
});

test("detectAiDegradedState does NOT trigger Degraded Mode when batch has QUARANTINED files", () => {
  const dossier = {
    documents: [{ fileId: "f1", status: "PENDING" }],
    inventory: {
      batchId: "b1",
      declaredCount: 2,
      receivedCount: 1,
      items: [
        { clientFileId: "c1", state: "RECEIVED", reasonCode: null },
        { clientFileId: "c2", state: "QUARANTINED", reasonCode: "ACTIVE_CONTENT_BLOCKED" },
      ],
    },
  };
  const state = detectAiDegradedState({
    dossier,
    pendingElapsedSeconds: 60,
  });
  assert.equal(state.isDegraded, false);
});

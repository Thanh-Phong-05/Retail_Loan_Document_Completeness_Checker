import test from "node:test";
import assert from "node:assert/strict";
import { describeSelection, hasBlockedInput, receivedFiles, uploadAttempt } from "../src/services/intakeInventory.js";

const first = { name: "first.png" };
const unreadable = { name: "corrupt.jpg" };
const last = { name: "last.png" };
const { files, inventory } = describeSelection([
  { file: first },
  { code: "ENCRYPTED", fileName: "local.pdf", reason: "private" },
  { file: unreadable },
  { file: last },
]);
const dossier = {
  documents: [{ fileId: "last" }, { fileId: "first" }],
  inventory: {
    batchId: "batch", declaredCount: 4, receivedCount: 2,
    items: [
      { clientFileId: "U01", source: "SERVER", state: "RECEIVED", fileId: "first" },
      { clientFileId: "U02", source: "CLIENT", state: "BLOCKED", reasonCode: "ENCRYPTED" },
      { clientFileId: "U03", source: "SERVER", state: "BLOCKED", reasonCode: "DOCUMENT_READ_ERROR" },
      { clientFileId: "U04", source: "SERVER", state: "RECEIVED", fileId: "last" },
    ],
  },
};

test("only position and reason are sent for client blocks", () => {
  assert.deepEqual(files, [first, unreadable, last]);
  assert.deepEqual(inventory, { declaredCount: 4, blocked: [{ position: 2, reasonCode: "ENCRYPTED" }] });
});

test("preview mapping survives both kinds of rejection and reordered documents", () => {
  assert.deepEqual(receivedFiles(dossier, inventory, files), [["first", first], ["last", last]]);
  assert.equal(hasBlockedInput(dossier), true);
  assert.equal(hasBlockedInput({}), false);
});

test("missing or inconsistent receipts never produce preview mappings", () => {
  for (const mutate of [
    d => delete d.inventory,
    d => d.inventory.receivedCount++,
    d => d.inventory.items.pop(),
    d => d.inventory.items[1].source = "SERVER",
    d => d.inventory.items[1].reasonCode = "INVALID_FORMAT",
    d => d.inventory.items[2].fileId = "first",
    d => d.inventory.items[3].fileId = "first",
    d => d.inventory.items[3].clientFileId = "U01",
    d => d.documents.push({ fileId: "first" }),
  ]) {
    const changed = structuredClone(dossier);
    mutate(changed);
    assert.equal(receivedFiles(changed, inventory, files), null);
  }
});

test("quarantined files cannot receive preview URLs or be declared by the client", () => {
  const changed = structuredClone(dossier);
  const item = changed.inventory.items[2];
  item.state = "QUARANTINED";
  item.reasonCode = "SCAN_UNAVAILABLE";
  assert.deepEqual(receivedFiles(changed, inventory, files), [["first", first], ["last", last]]);
  item.fileId = "forbidden";
  assert.equal(receivedFiles(changed, inventory, files), null);
  delete item.fileId;
  changed.inventory.items[1].state = "QUARANTINED";
  assert.equal(receivedFiles(changed, inventory, files), null);
});

test("only a retry of the same form reuses its upload key", () => {
  const entries = [{ file: first }];
  const attempt = uploadAttempt(null, entries, "APP-1", "Synthetic");
  assert.match(attempt.requestId, /^[a-f0-9]{32}$/);
  assert.equal(uploadAttempt(attempt, entries, "APP-1", "Synthetic"), attempt);
  assert.notEqual(uploadAttempt(attempt, [...entries], "APP-1", "Synthetic").requestId, attempt.requestId);
  assert.notEqual(uploadAttempt(attempt, entries, "APP-2", "Synthetic").requestId, attempt.requestId);
  assert.notEqual(uploadAttempt(attempt, entries, "APP-1", "Other").requestId, attempt.requestId);
});

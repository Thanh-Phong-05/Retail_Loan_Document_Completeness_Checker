import { test } from "node:test";
import assert from "node:assert/strict";
import { bulkCandidates, groupFields } from "../src/components/verificationGroups.js";

const make = (fieldKey, extra = {}) => ({
  fieldKey, docType: "NATIONAL_ID", rawValue: "An", normalizedValue: "AN",
  verificationStatus: "UNVERIFIED", confidence: 0.95, fieldRevision: 1, ...extra,
});
const draftsFor = rows => Object.fromEntries(rows.map(row => [row.fieldKey, {
  verificationStatus: row.verificationStatus, expectedFieldRevision: row.fieldRevision,
}]));

test("preserve separate keys per document and unknown groups", () => {
  const fields = [
    make("full_name@a", { docType: "LABOR_CONTRACT" }), make("full_name@b"),
    make("unmapped", { docType: null }),
  ];
  const groups = groupFields(fields, "all");
  assert.deepEqual(groups.map(g => g.type), ["NATIONAL_ID", "LABOR_CONTRACT", "UNKNOWN"]);
  assert.deepEqual(bulkCandidates(groups[0].visible, draftsFor(fields)), [fields[1]]);
});

test("only persisted approvals count and pending exceptions come first", () => {
  const fields = [make("name"), make("blank", { normalizedValue: null }),
    make("modified", { verificationStatus: "MODIFIED" }),
    make("rejected", { verificationStatus: "REJECTED" }),
    make("approved", { verificationStatus: "VERIFIED" })];
  const [group] = groupFields(fields, "pending");
  assert.equal(group.done, 2);
  assert.equal(group.priority, 2);
  assert.deepEqual(group.visible.map(f => f.fieldKey), ["blank", "rejected", "name"]);
  assert.deepEqual(groupFields(fields, "verified")[0].visible, [fields[2], fields[4]]);
  assert.equal(groupFields(fields, "all")[0].visible.length, 5);
});

test("batch skips ambiguous, flagged, previously reviewed or edited fields", () => {
  const rows = [
    make("good"), make("blank", { normalizedValue: " " }), make("signature_hint@a"),
    make("low", { confidence: 0.69 }), make("unknown", { confidence: null }),
    make("issue", { issue: "conflict" }), make("flag", { needsReview: true }),
    make("rejected", { verificationStatus: "REJECTED" }), make("changed"),
    make("full_name", { normalizedValue: "BÊN B" }), make("stale"), make("edited"),
    make("approved", { verificationStatus: "VERIFIED" }),
  ];
  const drafts = draftsFor(rows);
  drafts.changed.verificationStatus = "MODIFIED";
  drafts.stale.expectedFieldRevision = 0;
  drafts.edited.edited = true;
  assert.deepEqual(bulkCandidates(rows, drafts), [rows[0]]);
});

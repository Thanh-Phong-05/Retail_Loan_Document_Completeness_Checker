import { REQUIRED_DOC_ORDER } from "../constants/statusCodes.js";

export function isVerified(field) {
  return ["VERIFIED", "MODIFIED"].includes(field.verificationStatus);
}

export function reviewReason(field) {
  if (field.verificationStatus === "REJECTED") return "Đã từ chối";
  if (field.fieldKey.split("@")[0] === "signature_hint") return "Kiểm tra vùng ký";
  // Older extractions sometimes contained only a label, even at high confidence.
  const value = String(field.normalizedValue ?? "").trim();
  if (/^(?:\(?bên [ab]\)?\s*:?$|full name$|khách hàng\s|vay:)/iu.test(value)) return "Kiểm tra nhãn";
  if (!value) return "Thiếu giá trị";
  if (field.needsReview || field.issue || !String(field.rawValue ?? "").trim()) return "Cần đối chiếu";
  // Match LOW_CONF in field_extractor.py. Missing confidence is not a safe bulk candidate.
  if (!Number.isFinite(field.confidence) || field.confidence < 0.7 || field.confidence > 1)
    return "Kiểm tra độ tin cậy";
  return "";
}

export function groupFields(fields, filter) {
  const groups = new Map(REQUIRED_DOC_ORDER.map(type => [type, []]));
  for (const field of fields) {
    const type = field.docType || "UNKNOWN";
    if (!groups.has(type)) groups.set(type, []);
    groups.get(type).push(field);
  }
  return Array.from(groups, ([type, items]) => {
    const done = items.filter(isVerified).length;
    const pending = items.filter(f => !isVerified(f));
    const priority = pending.filter(reviewReason);
    const normal = pending.filter(f => !reviewReason(f));
    const visible = [
      ...(filter === "verified" ? [] : [...priority, ...normal]),
      ...(filter === "pending" ? [] : items.filter(isVerified)),
    ];
    return { type, items, done, priority: priority.length, visible };
  }).filter(group => group.visible.length);
}

export function bulkCandidates(visible, drafts) {
  return visible.filter(field => {
    const draft = drafts[field.fieldKey];
    return field.verificationStatus === "UNVERIFIED" && !reviewReason(field)
      && draft?.verificationStatus === "UNVERIFIED" && !draft.edited
      && draft.expectedFieldRevision === field.fieldRevision;
  });
}

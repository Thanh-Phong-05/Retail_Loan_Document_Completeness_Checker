export const MAX_FILES = 20;

export function describeSelection(entries) {
  const blocked = [];
  const files = [];
  entries.forEach((entry, index) => {
    if (entry.file) files.push(entry.file);
    else blocked.push({ position: index + 1, reasonCode: entry.code });
  });
  return { files, inventory: { declaredCount: entries.length, blocked } };
}

export function hasBlockedInput(dossier) {
  const receipt = dossier?.inventory;
  return Boolean(receipt && receipt.receivedCount < receipt.declaredCount);
}

// Keep one key for retries of this selection, including an ambiguous network timeout.
export function uploadAttempt(previous, entries, applicationId, applicantName) {
  if (previous && previous.entries === entries && previous.applicationId === applicationId &&
      previous.applicantName === applicantName) return previous;
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  const requestId = Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
  return { entries, applicationId, applicantName, requestId };
}

// Match the receipt to the selection even when the server blocks a middle file.
export function receivedFiles(dossier, inventory, files) {
  if (!inventory) return (dossier.documents || []).map((doc, i) => [doc.fileId, files[i]]);
  const receipt = dossier.inventory;
  const sent = new Map(inventory.blocked.map((item) => [item.position, item.reasonCode]));
  const documents = new Set(dossier.documents?.map((doc) => doc.fileId));
  if (!receipt?.batchId || !Array.isArray(receipt.items) || !documents.size ||
      documents.size !== dossier.documents.length || receipt.declaredCount !== inventory.declaredCount ||
      receipt.items?.length !== inventory.declaredCount ||
      receipt.receivedCount !== documents.size) return null;
  let next = 0;
  const result = [];
  for (const [index, item] of receipt.items.entries()) {
    if (item?.clientFileId !== "U" + String(index + 1).padStart(2, "0")) return null;
    const withheld = item.state === "BLOCKED" || item.state === "QUARANTINED";
    if (withheld && (item.fileId || !item.reasonCode)) return null;
    if (sent.has(index + 1)) {
      if (item.state !== "BLOCKED" || item.source !== "CLIENT" || item.reasonCode !== sent.get(index + 1)) return null;
      continue;
    }
    const file = files[next++];
    if (!file || item.source !== "SERVER") return null;
    if (withheld) continue;
    if (item.state !== "RECEIVED" || !item.fileId || !documents.delete(item.fileId)) return null;
    result.push([item.fileId, file]);
  }
  return documents.size || next !== files.length ? null : result;
}

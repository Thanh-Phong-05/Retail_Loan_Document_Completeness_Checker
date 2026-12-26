/**
 * Sprint 5 helpers:
 * 1. Parse HTTP 409 Conflict (RFC 7807 ProblemDetail) across all review write actions.
 * 2. Detect AI/OCR Degraded Mode (Manual Fallback per RFP OPS-01 & Section 6).
 */

const VERSION_CONFLICT_CODES = new Set([
  "STALE_DOSSIER_VERSION",
  "VERSION_CONFLICT",
  "STALE_REVIEW_EVIDENCE",
  "CONFIRM_IN_PROGRESS",
  "DOSSIER_ALREADY_CONFIRMED",
  "EXCEPTION_ALREADY_DECIDED",
  "EXCEPTION_EXPIRED",
]);

const CONFLICT_MESSAGES_VI = {
  STALE_DOSSIER_VERSION:
    "Hồ sơ đã có phiên bản mới trên máy chủ. Vui lòng tải lại phiên bản mới nhất trước khi tiếp tục thao tác.",
  VERSION_CONFLICT:
    "Phiên bản hồ sơ bạn đang xem đã cũ (xung đột expectedVersion). Vui lòng tải lại dữ liệu mới nhất.",
  STALE_REVIEW_EVIDENCE:
    "Bằng chứng thẩm định vừa thay đổi trong lúc xác nhận. Hãy tải lại để rà soát lại dữ liệu mới nhất.",
  CONFIRM_IN_PROGRESS:
    "Hồ sơ đang có một giao dịch xác nhận Camunda khác đang chạy. Vui lòng tải lại trạng thái sau vài giây.",
  DOSSIER_ALREADY_CONFIRMED:
    "Hồ sơ này đã được xác nhận bàn giao (READY_FOR_CREDIT_REVIEW) bởi một cán bộ khác.",
  EXCEPTION_ALREADY_DECIDED:
    "Đề xuất ngoại lệ này đã được một Checker khác xử lý trước đó.",
  EXCEPTION_EXPIRED:
    "Đề xuất ngoại lệ đã hết hạn hiệu lực và không thể phê duyệt.",
  DOSSIER_NOT_ELIGIBLE:
    "Hồ sơ chưa đủ điều kiện xác nhận bàn giao (cần đủ chứng từ hợp lệ và hoàn tất xác minh 3 lớp).",
  UNVERIFIED_FIELDS_REMAINING:
    "Cần hoàn tất xác minh toàn bộ các trường dữ liệu 3 lớp trước khi niêm phong bản chụp hồ sơ.",
};

export function parseConflictError(err) {
  const status = err?.response?.status;
  const data = err?.response?.data || {};
  const code = String(data.code || "").trim().toUpperCase();
  const rawDetail = data.detail || data.message || err?.message || "";

  const isConflict = status === 409 || VERSION_CONFLICT_CODES.has(code);
  if (!isConflict) {
    return {
      isConflict: false,
      isVersionConflict: false,
      status: status || null,
      code: code || null,
      headline: null,
      message: rawDetail || "Đã xảy ra lỗi khi gọi máy chủ.",
    };
  }

  const resolvedCode = code || "VERSION_CONFLICT";
  const isVersionConflict =
    VERSION_CONFLICT_CODES.has(resolvedCode) || resolvedCode === "HTTP_409";
  const mappedMessage = CONFLICT_MESSAGES_VI[resolvedCode];

  return {
    isConflict: true,
    isVersionConflict,
    status: 409,
    code: resolvedCode,
    headline: isVersionConflict
      ? "Xung đột phiên bản hồ sơ (HTTP 409 Conflict)"
      : "Không thể hoàn tất thao tác (HTTP 409)",
    message: mappedMessage
      ? rawDetail && rawDetail !== mappedMessage
        ? `${mappedMessage} (${rawDetail})`
        : mappedMessage
      : rawDetail || CONFLICT_MESSAGES_VI.VERSION_CONFLICT,
  };
}

const OUTAGE_KEYWORDS = [
  "unavailable",
  "connection refused",
  "timed out",
  "timeout",
  "econnrefused",
  "bad gateway",
  "service unavailable",
  "ai ocr",
  "gián đoạn",
  "không kết nối",
];

export function getQuarantinedItems(dossier) {
  const inventoryItems = Array.isArray(dossier?.inventory?.items)
    ? dossier.inventory.items.filter(
        (item) => String(item?.state || "").toUpperCase() === "QUARANTINED"
      )
    : [];
  const docItems = Array.isArray(dossier?.documents)
    ? dossier.documents.filter(
        (doc) => String(doc?.status || "").toUpperCase() === "QUARANTINED"
      )
    : [];
  const items = inventoryItems.length > 0 ? inventoryItems : docItems;
  return {
    hasQuarantined: items.length > 0,
    count: items.length,
    items,
  };
}

export function detectAiDegradedState({
  dossier,
  fieldsError = null,
  pendingElapsedSeconds = 0,
  manualOverride = false,
  timeoutThresholdSeconds = 25,
}) {
  if (manualOverride) {
    return {
      isDegraded: true,
      autoDetected: false,
      reason:
        "Cán bộ đã bật chế độ rà soát thủ công (Manual Fallback). Xem PDF và xác minh thủ công vẫn hoạt động đầy đủ.",
    };
  }

  // When Backend intentionally skips OCR because the batch has QUARANTINED file(s),
  // never falsely label AI/OCR as degraded/outage.
  if (getQuarantinedItems(dossier).hasQuarantined) {
    return {
      isDegraded: false,
      autoDetected: false,
      reason: null,
    };
  }

  if (fieldsError) {
    const status = fieldsError?.response?.status;
    if (!status || status === 502 || status === 503 || status === 504) {
      return {
        isDegraded: true,
        autoDetected: true,
        reason:
          "Dịch vụ AI/Trích xuất dữ liệu tạm thời không phản hồi (502/503/504). Hệ thống tự chuyển sang chế độ giảm cấp (Degraded Mode) để cán bộ tiếp tục rà soát thủ công.",
      };
    }
  }

  const docs = dossier?.documents || [];
  const hasPending = docs.some(
    (d) => String(d.status || "").toUpperCase() === "PENDING"
  );
  if (hasPending && pendingElapsedSeconds >= timeoutThresholdSeconds) {
    return {
      isDegraded: true,
      autoDetected: true,
      reason: `AI/OCR chưa trả kết quả sau ${pendingElapsedSeconds} giây (nghi ngờ dịch vụ AI gián đoạn hoặc hàng đợi chậm). Bạn có thể xem PDF và phân loại/xác nhận thủ công ngay bên dưới.`,
    };
  }

  const outageDoc = docs.find((d) => {
    const reason = String(d.reason || "").toLowerCase();
    return OUTAGE_KEYWORDS.some((kw) => reason.includes(kw));
  });
  if (outageDoc) {
    return {
      isDegraded: true,
      autoDetected: true,
      reason: `Phát hiện lỗi dịch vụ AI trên tệp ${outageDoc.fileName}: "${outageDoc.reason}". Chuyển sang chế độ rà soát thủ công.`,
    };
  }

  return {
    isDegraded: false,
    autoDetected: false,
    reason: null,
  };
}

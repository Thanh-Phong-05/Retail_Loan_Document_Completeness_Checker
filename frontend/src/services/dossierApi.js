import axios from "axios";
import { applyApiCredentials } from "./apiAuthentication";

export const API_BASE_URL = import.meta.env.DEV
    ? ""
    : (import.meta.env.VITE_API_BASE_URL || "http://localhost:8080");

const apiClient = axios.create({
  baseURL: API_BASE_URL,
  timeout: 30000,
  xsrfCookieName: "XSRF-TOKEN",
  xsrfHeaderName: "X-XSRF-TOKEN",
});

apiClient.interceptors.request.use((config) => applyApiCredentials(config, API_BASE_URL));

// Đăng ký tài khoản Khách hàng mới
export async function registerCustomer({ identifier, fullName, phone, password }) {
  const response = await apiClient.post("/api/v1/auth/register", {
    identifier,
    fullName,
    phone,
    password,
  });
  return response.data;
}

// Upload hồ sơ
export async function uploadDossier({
                                      applicationId,
                                      productType,
                                      applicantName,
                                      files,
                                      inventory,
                                    }) {
  const formData = new FormData();

  const metadataPayload = {
    applicationId,
    productType,
    applicantName,
    inventory,
  };

  const metadataBlob = new Blob(
      [JSON.stringify(metadataPayload)],
      { type: "application/json" }
  );

  formData.append("metadata", metadataBlob);

  files.forEach((file) => {
    formData.append("files", file);
  });

  const response = await apiClient.post(
      inventory ? "/api/v1/dossiers/upload-inventory" : "/api/v1/dossiers/upload",
      formData,
      { timeout: 150_000 }
  );

  return response.data;
}

// Lấy danh sách hồ sơ từ Backend (tùy chọn lọc theo applicantName)
export async function getDossiers(applicantName) {
  const params =
      applicantName && applicantName.trim()
          ? { applicantName: applicantName.trim() }
          : undefined;
  const response = await apiClient.get("/api/v1/dossiers", { params });
  return response.data;
}

// Lấy chi tiết hồ sơ từ Backend
export async function getDossierById(applicationId) {
  const response = await apiClient.get(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}`
  );

  return response.data;
}

// Xác nhận bàn giao hồ sơ
// Backend yêu cầu expectedVersion
export async function confirmDossier(
    applicationId,
    { reviewerName, note, expectedVersion }
) {
  const response = await apiClient.post(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/confirm`,
      {
        reviewerName,
        note,
        expectedVersion,
      }
  );

  return {
    ...response.data,
    httpStatus: response.status,
  };
}

// Lấy trạng thái xử lý Confirm khi Backend trả 202
export async function getConfirmOperationStatus(
    applicationId,
    operationId
) {
  const response = await apiClient.get(
      `/api/v1/dossiers/${encodeURIComponent(
          applicationId
      )}/confirm-operations/${encodeURIComponent(operationId)}`
  );

  return response.data;
}

// Yêu cầu bổ sung hồ sơ (khớp DTO RequestSupplementRequest của Backend)
export async function requestSupplementDossier(
    applicationId,
    { reason, requestedBy, missingDocuments }
) {
  const response = await apiClient.post(
      `/api/v1/dossiers/${encodeURIComponent(
          applicationId
      )}/request-supplement`,
      {
        reason,
        requestedBy,
        missingDocuments: missingDocuments || [],
      }
  );

  return response.data;
}

// Lấy lịch sử yêu cầu bổ sung (AuditLogs) từ Backend
export async function getSupplementRequests(applicationId) {
  const response = await apiClient.get(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/supplement-requests`
  );

  return response.data;
}

// P1.2: Cán bộ rà soát/chỉnh sửa từng chứng từ (Human-in-the-loop)
export async function reviewDossierFile(
    applicationId,
    fileId,
    { decision, overrideDocType, note, reviewerPageAnchor }
) {
  const response = await apiClient.patch(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/files/${encodeURIComponent(fileId)}/review`,
      {
        decision: decision || null,
        overrideDocType: overrideDocType || null,
        reviewerPageAnchor: reviewerPageAnchor ?? null,
        note: note ?? null,
      }
  );

  return response.data;
}

// Vô hiệu hóa trạng thái sẵn sàng (STALE) theo 1 trong 5 mã nguyên nhân
export async function invalidateDossier(
    applicationId,
    { staleReasonCode, reasonDetail, affectedDocumentTypes, triggeredBy, lenderId }
) {
  const response = await apiClient.post(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/invalidate`,
      {
        staleReasonCode,
        reasonDetail,
        affectedDocumentTypes: affectedDocumentTypes || [],
        triggeredBy,
        lenderId,
      }
  );

  return response.data;
}

// P1.1: Xuất gói bằng chứng chuẩn RFP (DAT 01-06 / ARC 05)
export async function exportDossierEvidence(applicationId) {
  const response = await apiClient.get(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/export`
  );

  return response.data;
}

// P2.1: Quản lý Ngoại lệ / Miễn giảm có kiểm soát (Maker-Checker - RFP REV 02, REV 05)
export async function listDossierExceptions(applicationId) {
  const response = await apiClient.get(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/exceptions`
  );
  return response.data;
}

export async function createDossierException(
    applicationId,
    { docType, basis, scope, expiryDays }
) {
  const response = await apiClient.post(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/exceptions`,
      { docType, basis, scope, expiryDays }
  );
  return response.data;
}

export async function decideDossierException(
    applicationId,
    exceptionId,
    { decision, note }
) {
  const response = await apiClient.post(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/exceptions/${encodeURIComponent(exceptionId)}/decide`,
      { decision, note }
  );
  return response.data;
}

// Cán bộ xác nhận đã rà soát phần bị ảnh hưởng và mở lại lượt rà soát (STALE -> REVIEW_NEEDED)
export async function reopenDossierReview(
    applicationId,
    { affectedSectionConfirmed, reviewerName, note, verifiedDocumentTypes, lenderId, expectedVersion }
) {
  const response = await apiClient.post(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/reopen-review`,
      {
        affectedSectionConfirmed,
        expectedVersion,
        reviewerName,
        note,
        verifiedDocumentTypes: verifiedDocumentTypes || [],
        lenderId,
      }
  );

  return response.data;
}

// Lấy lịch sử quyết định bất biến (chỉ đọc) từ Backend
export async function getDecisionHistory(applicationId, lenderId) {
  const params = lenderId ? { lenderId } : undefined;
  const response = await apiClient.get(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/decision-history`,
      { params }
  );

  return response.data;
}

// Sprint 4 (Phúc BE): Lấy bảng đối chiếu dữ liệu 3 lớp (raw_value - normalized_value - verified_value)
export async function getExtractedFields(applicationId, version) {
  const params = version ? { version } : undefined;
  const response = await apiClient.get(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/fields`,
      { params }
  );
  return response.data;
}

// Seed / upsert các trường trích xuất (dùng cho fallback nháp trước khi verify)
export async function upsertAiFields(applicationId, { dossierVersion, fields }) {
  const response = await apiClient.post(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/fields/ai`,
      { dossierVersion, fields }
  );
  return response.data;
}

// Sprint 4 (Phúc BE): Cán bộ OFFICER/REVIEWER xác minh hoặc chỉnh sửa lớp 3 (verifiedValue)
export async function verifyExtractedFields(
    applicationId,
    { dossierVersion, fields }
) {
  const response = await apiClient.patch(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/fields/verify`,
      { dossierVersion, fields }
  );
  return response.data;
}

// Sprint 4 (Phúc BE): Quản lý ngoại lệ 2 cấp Maker-Checker (/governance/exceptions)
export async function listGovernanceExceptions(applicationId) {
  const response = await apiClient.get(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/governance/exceptions`
  );
  return response.data;
}

export async function createGovernanceException(
    applicationId,
    { dossierVersion, exceptionType, justification }
) {
  const response = await apiClient.post(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/governance/exceptions`,
      { dossierVersion, exceptionType, justification }
  );
  return response.data;
}

export async function decideGovernanceException(
    applicationId,
    exceptionId,
    { decision, comment }
) {
  const response = await apiClient.post(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/governance/exceptions/${encodeURIComponent(exceptionId)}/decision`,
      { decision, comment }
  );
  return response.data;
}

// Sprint 4 (Phúc BE): Niêm phong & kiểm chứng bản chụp hồ sơ (Snapshot Seal)
export async function sealDossierSnapshot(applicationId, version) {
  const params = version ? { version } : undefined;
  const response = await apiClient.post(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/snapshot`,
      null,
      { params }
  );
  return response.data;
}

export async function verifyDossierSnapshot(applicationId, version) {
  const params = version ? { version } : undefined;
  const response = await apiClient.get(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/snapshot/verify`,
      { params }
  );
  return response.data;
}

// Sprint 4 (Thành BE): Tải gói bằng chứng kiểm toán ngoại tuyến (.zip gồm JSON, CSV an toàn, PDF/DOCX)
export async function downloadEvidenceZip(applicationId, dossierVersion) {
  const params = dossierVersion ? { dossierVersion } : undefined;
  const response = await apiClient.get(
      `/api/v1/dossiers/${encodeURIComponent(applicationId)}/export.zip`,
      {
        params,
        responseType: "blob",
      }
  );
  return response.data;
}

// URL xem PDF thật từ Backend
export function getDocumentFileUrl(applicationId, fileId) {
  return `${API_BASE_URL}/api/v1/dossiers/${encodeURIComponent(
      applicationId
  )}/files/${encodeURIComponent(fileId)}/content`;
}

// SUB-305.5: Lấy nội dung PDF, PNG, JPG từ Backend
export async function getDocumentFile(applicationId, fileId, signal) {
  const response = await apiClient.get(
      `/api/v1/dossiers/${encodeURIComponent(
          applicationId
      )}/files/${encodeURIComponent(fileId)}/content`,
      {
        responseType: "blob",
        signal,
      }
  );

  if (!response.data || response.data.size === 0) {
    throw new Error("Tệp tài liệu không có nội dung.");
  }

  return response.data;
}

// Tính SHA-256 của file
// Giữ nguyên chức năng có sẵn
export async function computeSha256(file) {
  if (window?.crypto?.subtle && file?.arrayBuffer) {
    const buffer = await file.arrayBuffer();

    const hashBuffer = await window.crypto.subtle.digest(
        "SHA-256",
        buffer
    );

    const hashArray = Array.from(new Uint8Array(hashBuffer));

    return hashArray
        .map((b) => b.toString(16).padStart(2, "0"))
        .join("");
  }

  return Array.from({ length: 64 }, () =>
      Math.floor(Math.random() * 16).toString(16)
  ).join("");
}
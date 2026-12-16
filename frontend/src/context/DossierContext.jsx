
import { createContext, useContext, useEffect, useState } from "react";
import { INITIAL_MOCK_DOSSIERS } from "../data/mockDossiers";
import {
  DOC_TYPE_META,
  PRODUCT_TYPES,
  REQUIRED_DOC_ORDER,
  normalizeDocStatus,
  normalizeDocType,
} from "../constants/statusCodes";
import * as dossierApi from "../services/dossierApi";

const DOSSIERS_STORAGE_KEY = "meridian_dossiers_v1";
const DRAFT_STORAGE_KEY = "meridian_loan_draft_v1";

const DEFAULT_DRAFT_LOAN = {
  applicationId: "",
  applicantName: "",
  productType: PRODUCT_TYPES.UNSECURED_SALARIED_LOAN,
  loanAmount: "100.000.000 VNĐ",
  termAndBranch: "24 tháng · CN TP. Hồ Chí Minh",
};

const DossierContext = createContext(null);

function loadStoredDossiers() {
  try {
    const raw = localStorage.getItem(DOSSIERS_STORAGE_KEY);
    if (raw) {
      const parsed = JSON.parse(raw);
      if (Array.isArray(parsed) && parsed.length > 0) return parsed;
    }
  } catch {
    // Fallback to initial mock data
  }
  return INITIAL_MOCK_DOSSIERS;
}

function loadStoredDraft() {
  try {
    // Clean up legacy localStorage draft that could leak another account's applicationId
    localStorage.removeItem(DRAFT_STORAGE_KEY);
    const raw = sessionStorage.getItem(DRAFT_STORAGE_KEY);
    if (raw) return { ...DEFAULT_DRAFT_LOAN, ...JSON.parse(raw) };
  } catch {
    // Fallback
  }
  return DEFAULT_DRAFT_LOAN;
}

function getAnalysisReason(analysis, status) {
  if (analysis.error) {
    return `Không xử lý được tệp: ${analysis.error}`;
  }

  switch (status) {
    case "MISSING_BACK_SIDE":
      return "Thiếu mặt sau CCCD/CMND.";
    case "PERIOD_GAP":
      return `Thiếu kỳ sao kê${analysis.missingPeriod ? `: ${analysis.missingPeriod}` : "."}`;
    case "MISSING_SIGNATURE":
      return "Không tìm thấy chữ ký hoặc dấu mộc ở trang cuối.";
    case "BLURRY":
      return "Ảnh giấy tờ bị mờ hoặc không đọc rõ.";
    case "UNKNOWN":
      return "AI chưa nhận diện chắc chắn loại giấy tờ; cần cán bộ rà soát.";
    default:
      return "AI đã nhận diện và kiểm tra theo nội dung tệp.";
  }
}

function computeSummaryNote(docs = [], completenessStatus, staleReasonCode) {
  if (completenessStatus === "STALE") {
    return `Hồ sơ mất hiệu lực (${staleReasonCode || "STALE"}) — Cần mở lại rà soát`;
  }
  const issueDoc = docs.find(
    (doc) => doc.status && doc.status !== "VALID" && doc.status !== "PENDING"
  );
  if (issueDoc) {
    if (issueDoc.missingPeriod) {
      return `Thiếu sao kê kỳ ${issueDoc.missingPeriod}${
        issueDoc.pageAnchor ? ` (Trang ${issueDoc.pageAnchor})` : ""
      }`;
    }
    if (issueDoc.reason) return issueDoc.reason;
    return `Cảnh báo ${issueDoc.status}${
      issueDoc.pageAnchor ? ` (Trang ${issueDoc.pageAnchor})` : ""
    }`;
  }
  const pendingDoc = docs.find((doc) => doc.status === "PENDING");
  if (pendingDoc) {
    return "Đang chờ AI/OCR phân tích";
  }
  if (completenessStatus === "READY_FOR_CREDIT_REVIEW") {
    return `Đủ ${docs.length}/${docs.length} chứng từ hợp lệ`;
  }
  return docs.length > 0 ? `${docs.length} tệp chứng từ` : "Chưa có tài liệu";
}

function normalizeBackendDossier(d) {
  const docs = (d.documents || []).map((doc) => ({
    ...doc,
    machineDocType: normalizeDocType(doc.docType),
    docType: normalizeDocType(doc.reviewerOverrideDocType || doc.docType),
    status: normalizeDocStatus(doc.status),
  }));
  return {
    ...d,
    loanAmount: d.loanAmount || "100.000.000 VNĐ",
    branch: d.branch || "TP. Hồ Chí Minh",
    evaluatedAt: d.evaluatedAt || d.versionCreatedAt,
    summaryNote:
      d.summaryNote ||
      computeSummaryNote(docs, d.completenessStatus, d.staleReasonCode),
    readinessStale: Boolean(d.readinessStale || d.completenessStatus === "STALE"),
    documents: docs,
    auditLogs: d.auditLogs || [],
    staleReasonCode: d.staleReasonCode || null,
    staleReasonDetail: d.staleReasonDetail || null,
    staleAt: d.staleAt || null,
    affectedDocumentTypes: Array.isArray(d.affectedDocumentTypes)
      ? d.affectedDocumentTypes
      : [],
    reopenRequiredConfirmation: Boolean(d.reopenRequiredConfirmation),
    decisionHistory: Array.isArray(d.decisionHistory) ? d.decisionHistory : [],
  };
}

export function DossierProvider({ children }) {
  const [useMockApi, setUseMockApi] = useState(
    () => import.meta.env.VITE_USE_MOCK_API === "true"
  );

  const [dossiers, setDossiers] = useState(() =>
    import.meta.env.VITE_USE_MOCK_API === "true" ? loadStoredDossiers() : []
  );
  const [isLoading, setIsLoading] = useState(false);
  const [draftLoan, setDraftLoan] = useState(() => loadStoredDraft());
  const [fileUrlsByFileId, setFileUrlsByFileId] = useState({});
  const [syncError, setSyncError] = useState(null);

  useEffect(() => {
    if (!useMockApi) return;
    try {
      localStorage.setItem(
        DOSSIERS_STORAGE_KEY,
        JSON.stringify(dossiers)
      );
    } catch {
      // Ignore
    }
  }, [dossiers, useMockApi]);

  useEffect(() => {
    try {
      sessionStorage.setItem(
        DRAFT_STORAGE_KEY,
        JSON.stringify(draftLoan)
      );
    } catch {
      // Ignore
    }
  }, [draftLoan]);

  const refreshFromBackend = async (applicantName) => {
    if (useMockApi) return dossiers;

    setIsLoading(true);
    try {
      const list = await dossierApi.getDossiers(applicantName);

      const normalized = Array.isArray(list)
        ? list.map(normalizeBackendDossier)
        : [];

      setDossiers(normalized);
      setSyncError(null);

      return normalized;
    } catch (err) {
      const status = err?.response?.status;
      if (status === 401) {
        setSyncError(
          "Xác thực thất bại (HTTP 401): Tài khoản hoặc mật khẩu Backend không đúng. Vui lòng đăng xuất và đăng nhập lại."
        );
      } else if (status === 403) {
        setSyncError(
          "Tài khoản hiện tại không có quyền truy cập tài nguyên này (HTTP 403)."
        );
      } else {
        setSyncError(
          err?.response?.data?.detail ||
            err?.response?.data?.message ||
            "Không kết nối được API Backend tại http://localhost:8080 (vui lòng kiểm tra Spring Boot & SQL Server)."
        );
      }

      throw err;
    } finally {
      setIsLoading(false);
    }
  };

  useEffect(() => {
    if (!useMockApi) {
      setDossiers([]);
      refreshFromBackend().catch(() => {});
    } else {
      setSyncError(null);
      setDossiers(loadStoredDossiers());
    }
  }, [useMockApi]);

  const getDossier = (applicationId) =>
    dossiers.find((d) => d.applicationId === applicationId) || null;

  const fetchDossierDetail = async (applicationId) => {
    if (useMockApi) {
      return getDossier(applicationId);
    }

    const [raw, supplementHistory, decisionHistory] = await Promise.all([
      dossierApi.getDossierById(applicationId),
      dossierApi.getSupplementRequests(applicationId).catch(() => []),
      dossierApi.getDecisionHistory(applicationId).catch(() => []),
    ]);

    const mappedAuditLogs =
      Array.isArray(raw?.auditLogs) && raw.auditLogs.length > 0
        ? raw.auditLogs
        : Array.isArray(supplementHistory)
        ? supplementHistory.map((item, idx) => ({
            auditLogId:
              item.auditLogId || `supp-${applicationId}-${idx}`,
            action: item.action || "SUPPLEMENT_REQUESTED",
            actor: item.requestedBy || "Loan Officer",
            details: item.reason || item.details || "",
            createdAt: item.createdAt,
          }))
        : [];

    const resolvedDecisionHistory =
      Array.isArray(raw?.decisionHistory) && raw.decisionHistory.length > 0
        ? raw.decisionHistory
        : Array.isArray(decisionHistory)
        ? decisionHistory
        : [];

    const normalized = normalizeBackendDossier({
      ...raw,
      auditLogs: mappedAuditLogs,
      decisionHistory: resolvedDecisionHistory,
    });

    setDossiers((prev) => {
      const exists = prev.some(
        (d) => d.applicationId === applicationId
      );

      return exists
        ? prev.map((d) =>
            d.applicationId === applicationId
              ? normalized
              : d
          )
        : [normalized, ...prev];
    });

    return normalized;
  };

  const submitUpload = async ({
    applicationId,
    productType,
    applicantName,
    loanAmount,
    branch,
    files,
  }) => {
    const cleanId = applicationId.trim();
    const cleanName = applicantName.trim();
    const existingMock = useMockApi ? getDossier(cleanId) : null;
    const nextMockVersion = existingMock ? existingMock.version + 1 : 1;
    const mockAnalysis = useMockApi
      ? await dossierApi.analyzeUploadedFiles({
          applicationId: cleanId,
          dossierVersion: nextMockVersion,
          files,
        })
      : null;

    // Create local object URLs for preview
    const localObjectUrls = files.map((file) => ({
      name: file.name,
      url: URL.createObjectURL(file),
    }));

    if (!useMockApi) {
      const created = await dossierApi.uploadDossier({
        applicationId: cleanId,
        productType,
        applicantName: cleanName,
        files,
      });

      const normalized = normalizeBackendDossier(created);
      const urlMap = {};

      (normalized.documents || []).forEach((doc, idx) => {
        if (localObjectUrls[idx]) {
          urlMap[doc.fileId] = localObjectUrls[idx].url;
        }
      });

      setFileUrlsByFileId((prev) => ({
        ...prev,
        ...urlMap,
      }));

      setDossiers((prev) => {
        const exists = prev.some(
          (d) => d.applicationId === cleanId
        );

        return exists
          ? prev.map((d) =>
              d.applicationId === cleanId
                ? normalized
                : d
            )
          : [normalized, ...prev];
      });

      return normalized;
    }

    // Mock mode
    const nowIso = new Date().toISOString();
    const existing = existingMock;
    const nextVersion = nextMockVersion;
    const analysis = mockAnalysis;

    if (!Array.isArray(analysis?.results) || analysis.results.length !== files.length) {
      throw new Error("AI trả về số kết quả không khớp số tệp đã tải lên.");
    }

    const docs = await Promise.all(
      files.map(async (file, index) => {
        const analyzedFile = analysis.results[index];
        const fileId =
          `mock-${cleanId}-v${nextVersion}-${index + 1}-${Date.now()}`;

        const pageClasses = [
          ...new Set(
            (analyzedFile.pages || [])
              .map((page) => page.documentClass)
              .filter((type) => type && type !== "UNKNOWN")
          ),
        ];
        const docType = pageClasses.length === 1 ? pageClasses[0] : "UNKNOWN";
        const status = normalizeDocStatus(
          analyzedFile.fileStatus ?? analyzedFile.status
        );
        const pageAnchor =
          analyzedFile.pageAnchor ||
          analyzedFile.pages?.find((page) => page.needsReview)?.pageAnchor ||
          analyzedFile.pages?.[0]?.pageAnchor ||
          1;

        return {
          fileId,
          docType,
          fileName: file.name,
          contentType: file.type || "application/pdf",
          fileSize: file.size || 102400,
          fileHashSha256:
            analyzedFile.sha256 || (await dossierApi.computeSha256(file)),
          status,
          reason: analyzedFile.reason || getAnalysisReason(analyzedFile, status),
          missingPeriod: analyzedFile.missingPeriod || null,
          pageCount: analyzedFile.pages?.length || 0,
          pageAnchor,
        };
      })
    );

    const urlMap = {};

    docs.forEach((doc, idx) => {
      if (localObjectUrls[idx]) {
        urlMap[doc.fileId] = localObjectUrls[idx].url;
      }
    });

    setFileUrlsByFileId((prev) => ({
      ...prev,
      ...urlMap,
    }));

    const presentTypes = new Set(
      docs.map((d) => d.docType)
    );

    const missingTypes = REQUIRED_DOC_ORDER.filter(
      (req) => !presentTypes.has(req)
    );

    const incompleteReasons = docs
      .filter((doc) => ["MISSING_BACK_SIDE", "PERIOD_GAP"].includes(doc.status))
      .map((doc) =>
        doc.status === "MISSING_BACK_SIDE"
          ? "mặt sau CCCD/CMND"
          : `kỳ sao kê ${doc.missingPeriod || "còn thiếu"}`
      );
    const hasReviewIssues = docs.some((doc) =>
      ["BLURRY", "MISSING_SIGNATURE", "UNKNOWN"].includes(doc.status)
    );

    let completenessStatus = "READY_FOR_CREDIT_REVIEW";
    let summaryNote = "Đủ 4/4 chứng từ";

    if (missingTypes.length > 0 || incompleteReasons.length > 0) {
      completenessStatus = "INCOMPLETE";
      const missingNames = missingTypes.map(
        (type) => DOC_TYPE_META[type]?.shortTitle || type
      );
      summaryNote = `Thiếu: ${[...missingNames, ...incompleteReasons].join(", ")}`;
    } else if (hasReviewIssues) {
      completenessStatus = "REVIEW_NEEDED";
      summaryNote = "Có tài liệu cần cán bộ rà soát";
    }

    const newDossier = {
      applicationId: cleanId,
      productType,
      applicantName: cleanName,
      loanAmount:
        loanAmount ||
        draftLoan.loanAmount ||
        "100.000.000 VNĐ",
      branch:
        branch ||
        (draftLoan.termAndBranch?.includes("·")
          ? draftLoan.termAndBranch.split("·")[1].trim()
          : "TP. Hồ Chí Minh"),
      submissionDate: nowIso.slice(0, 10),
      version: nextVersion,
      versionCreatedAt: nowIso,
      evaluatedAt: nowIso,
      completenessStatus,
      summaryNote,
      documents: docs,
      auditLogs: [
        ...(existing?.auditLogs || []),
        {
          auditLogId: `log-${Date.now()}`,
          action: "DOSSIER_UPLOADED",
          actor: cleanName,
          details:
            `Nộp phiên bản v${nextVersion} gồm ${docs.length} tệp ` +
            "(SHA-256 đã xác thực).",
          createdAt: nowIso,
        },
      ],
    };

    setDossiers((prev) => {
      const exists = prev.some(
        (d) => d.applicationId === cleanId
      );

      return exists
        ? prev.map((d) =>
            d.applicationId === cleanId
              ? newDossier
              : d
          )
        : [newDossier, ...prev];
    });

    return newDossier;
  };

  // Connect real Confirm API
  const confirmHandoff = async (
    applicationId,
    { reviewerName, note }
  ) => {
    if (!useMockApi) {
      // Read current version from Backend
      const current = await dossierApi.getDossierById(
        applicationId
      );

      const expectedVersion = Number(current?.version);

      if (
        !Number.isSafeInteger(expectedVersion) ||
        expectedVersion < 1
      ) {
        throw new Error(
          "Không xác định được phiên bản hồ sơ từ Backend."
        );
      }

      const result = await dossierApi.confirmDossier(
        applicationId,
        {
          reviewerName,
          note,
          expectedVersion,
        }
      );

      // Backend returns ConfirmOperationStatus (state=COMPLETED) when Camunda is enabled,
      // or ConfirmDossierResponse (completenessStatus=READY_FOR_CREDIT_REVIEW) in local mode.
      if (
        result.state === "COMPLETED" ||
        result.completenessStatus === "READY_FOR_CREDIT_REVIEW"
      ) {
        await fetchDossierDetail(applicationId);
        return {
          ...result,
          state: result.state || "COMPLETED",
        };
      }

      // 202 Accepted: poll operation status until COMPLETED or timeout
      if (result.httpStatus === 202) {
        if (result.operationId) {
          for (let attempt = 0; attempt < 6; attempt += 1) {
            await new Promise((resolve) => setTimeout(resolve, 1200));
            try {
              const polled = await dossierApi.getConfirmOperationStatus(
                applicationId,
                result.operationId
              );
              if (polled?.state === "COMPLETED") {
                await fetchDossierDetail(applicationId);
                return { ...polled, httpStatus: 200 };
              }
              if (
                polled?.state === "FAILED" ||
                polled?.state === "REJECTED"
              ) {
                throw new Error(
                  polled?.detail ||
                    polled?.message ||
                    `Xác nhận bàn giao thất bại (${polled.state}).`
                );
              }
            } catch (pollErr) {
              if (
                pollErr instanceof Error &&
                pollErr.message.startsWith("Xác nhận bàn giao thất bại")
              ) {
                throw pollErr;
              }
            }
          }
        }
        return result;
      }

      throw new Error(
        `Phản hồi Confirm không hợp lệ: ${
          result.state || "UNKNOWN"
        }`
      );
    }

    // Keep existing Mock behavior
    const nowIso = new Date().toISOString();
    let result = null;

    setDossiers((prev) =>
      prev.map((d) => {
        if (d.applicationId !== applicationId) return d;

        result = {
          ...d,
          completenessStatus: "READY_FOR_CREDIT_REVIEW",
          summaryNote: "Đã xác nhận bàn giao tín dụng",
          evaluatedAt: nowIso,
          auditLogs: [
            ...(d.auditLogs || []),
            {
              auditLogId: `log-confirm-${Date.now()}`,
              action: "CONFIRMED_FOR_CREDIT_REVIEW",
              actor: reviewerName,
              details: note,
              createdAt: nowIso,
            },
          ],
        };

        return result;
      })
    );

    return result;
  };

  const requestSupplement = async (
    applicationId,
    { reviewerName, reason, missingDocuments }
  ) => {
    if (!useMockApi) {
      const suppResp = await dossierApi.requestSupplementDossier(
        applicationId,
        {
          reason,
          requestedBy: reviewerName,
          missingDocuments,
        }
      );

      // Re-fetch full dossier detail so documents/version stay intact
      try {
        const refreshed = await fetchDossierDetail(applicationId);
        return { ...refreshed, supplementResponse: suppResp };
      } catch {
        return suppResp;
      }
    }

    const nowIso = new Date().toISOString();
    let result = null;

    setDossiers((prev) =>
      prev.map((d) => {
        if (d.applicationId !== applicationId) return d;

        result = {
          ...d,
          completenessStatus: "INCOMPLETE",
          summaryNote:
            reason || "Cán bộ yêu cầu bổ sung hồ sơ",
          evaluatedAt: nowIso,
          auditLogs: [
            ...(d.auditLogs || []),
            {
              auditLogId: `log-supp-${Date.now()}`,
              action: "SUPPLEMENT_REQUESTED",
              actor: reviewerName,
              details: reason,
              createdAt: nowIso,
            },
          ],
        };

        return result;
      })
    );

    return result;
  };

  const reviewDocument = async (
    applicationId,
    fileId,
    { decision, overrideDocType, note }
  ) => {
    if (useMockApi) return null;
    const raw = await dossierApi.reviewDossierFile(applicationId, fileId, {
      decision,
      overrideDocType,
      note,
    });
    const normalized = normalizeBackendDossier(raw);
    setDossiers((prev) =>
      prev.map((d) =>
        d.applicationId === applicationId
          ? { ...d, ...normalized, auditLogs: d.auditLogs || [] }
          : d
      )
    );
    return normalized;
  };

  const exportEvidence = async (applicationId) => {
    return dossierApi.exportDossierEvidence(applicationId);
  };

  const invalidateDossier = async (
    applicationId,
    { staleReasonCode, reasonDetail, affectedDocumentTypes, triggeredBy }
  ) => {
    if (!useMockApi) {
      const resp = await dossierApi.invalidateDossier(applicationId, {
        staleReasonCode,
        reasonDetail,
        affectedDocumentTypes,
        triggeredBy,
      });
      await fetchDossierDetail(applicationId).catch(() => {});
      return resp;
    }

    const nowIso = new Date().toISOString();
    let updated = null;
    setDossiers((prev) =>
      prev.map((d) => {
        if (d.applicationId !== applicationId) return d;
        const prevHistory = Array.isArray(d.decisionHistory)
          ? d.decisionHistory
          : [];
        const hasReadyRecord = prevHistory.some(
          (item) => item.decisionStatus === "READY_FOR_CREDIT_REVIEW"
        );
        const preservedHistory = hasReadyRecord
          ? prevHistory
          : [
              {
                decisionId: `dec-ready-${Date.now() - 1000}`,
                applicationId,
                dossierVersion: d.version,
                decisionStatus: "READY_FOR_CREDIT_REVIEW",
                decidedBy: "officer",
                reviewerName: "Cán bộ tín dụng (bản ghi trước STALE)",
                staleReasonCode: null,
                affectedDocumentTypes: [],
                note: "Quyết định chốt sẵn sàng trước thời điểm STALE.",
                previousDecisionId: null,
                decidedAt: d.evaluatedAt || d.versionCreatedAt || nowIso,
                readOnly: true,
              },
              ...prevHistory,
            ];
        const staleRecord = {
          decisionId: `dec-stale-${Date.now()}`,
          applicationId,
          dossierVersion: d.version,
          decisionStatus: "STALE",
          decidedBy: triggeredBy || "system",
          reviewerName: triggeredBy || "Hệ thống kiểm soát thay đổi",
          staleReasonCode,
          affectedDocumentTypes: affectedDocumentTypes || [],
          note: reasonDetail || staleReasonCode,
          previousDecisionId: preservedHistory[0]?.decisionId || null,
          decidedAt: nowIso,
          readOnly: true,
        };
        updated = {
          ...d,
          completenessStatus: "STALE",
          staleReasonCode,
          staleReasonDetail: reasonDetail || staleReasonCode,
          staleAt: nowIso,
          affectedDocumentTypes: affectedDocumentTypes || [],
          reopenRequiredConfirmation: true,
          summaryNote: `Mất hiệu lực (${staleReasonCode}) — Cần mở lại rà soát`,
          decisionHistory: [staleRecord, ...preservedHistory],
          auditLogs: [
            ...(d.auditLogs || []),
            {
              auditLogId: `log-stale-${Date.now()}`,
              action: "DOSSIER_MARKED_STALE",
              actor: triggeredBy || "system",
              details: `[${staleReasonCode}] ${reasonDetail || ""}`.trim(),
              createdAt: nowIso,
            },
          ],
        };
        return updated;
      })
    );
    return updated;
  };

  const reopenReview = async (
    applicationId,
    { affectedSectionConfirmed, reviewerName, note, verifiedDocumentTypes }
  ) => {
    if (!useMockApi) {
      const resp = await dossierApi.reopenDossierReview(applicationId, {
        affectedSectionConfirmed,
        reviewerName,
        note,
        verifiedDocumentTypes,
      });
      await fetchDossierDetail(applicationId).catch(() => {});
      return resp;
    }

    const nowIso = new Date().toISOString();
    let updated = null;
    setDossiers((prev) =>
      prev.map((d) => {
        if (d.applicationId !== applicationId) return d;
        const reopenRecord = {
          decisionId: `dec-reopen-${Date.now()}`,
          applicationId,
          dossierVersion: d.version,
          decisionStatus: "REVIEW_NEEDED",
          decidedBy: reviewerName || "officer",
          reviewerName: reviewerName || "Loan Officer",
          staleReasonCode: d.staleReasonCode,
          affectedDocumentTypes:
            verifiedDocumentTypes || d.affectedDocumentTypes || [],
          note:
            note ||
            "Đã xác nhận kiểm tra lại phần bị ảnh hưởng và mở lại lượt rà soát.",
          previousDecisionId: d.decisionHistory?.[0]?.decisionId || null,
          decidedAt: nowIso,
          readOnly: true,
        };
        updated = {
          ...d,
          completenessStatus: "REVIEW_NEEDED",
          reopenRequiredConfirmation: false,
          summaryNote: "Đã mở lại rà soát sau STALE",
          decisionHistory: [reopenRecord, ...(d.decisionHistory || [])],
          auditLogs: [
            ...(d.auditLogs || []),
            {
              auditLogId: `log-reopen-${Date.now()}`,
              action: "REVIEW_REOPENED",
              actor: reviewerName || "Loan Officer",
              details:
                note ||
                "Cán bộ xác nhận đã kiểm tra phần bị ảnh hưởng và mở lại rà soát.",
              createdAt: nowIso,
            },
          ],
        };
        return updated;
      })
    );
    return updated;
  };

  const resetDemoData = () => {
    setDossiers(INITIAL_MOCK_DOSSIERS);
    setDraftLoan(DEFAULT_DRAFT_LOAN);

    try {
      localStorage.removeItem(DOSSIERS_STORAGE_KEY);
      localStorage.removeItem(DRAFT_STORAGE_KEY);
    } catch {
      // Ignore
    }
  };

  return (
    <DossierContext.Provider
      value={{
        dossiers,
        isLoading,
        useMockApi,
        setUseMockApi,
        syncError,
        draftLoan,
        setDraftLoan,
        fileUrlsByFileId,
        getDossier,
        fetchDossierDetail,
        refreshFromBackend,
        submitUpload,
        confirmHandoff,
        requestSupplement,
        reviewDocument,
        exportEvidence,
        invalidateDossier,
        reopenReview,
        resetDemoData,
      }}
    >
      {children}
    </DossierContext.Provider>
  );
}

export function useDossiers() {
  const ctx = useContext(DossierContext);

  if (!ctx) {
    throw new Error(
      "useDossiers must be used inside DossierProvider"
    );
  }

  return ctx;
}

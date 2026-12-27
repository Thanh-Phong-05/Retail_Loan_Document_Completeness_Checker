import { hasBlockedInput } from "../services/intakeInventory";
import IntakeNotice from "../components/IntakeNotice";

import { lazy, Suspense, useEffect, useMemo, useRef, useState } from "react";
import { useNavigate, useParams } from "react-router-dom";
import {
  AlertTriangle,
  ArrowRight,
  CheckCircle2,
  ChevronRight,
  CircleAlert,
  CircleCheck,
  Clock,
  Download,
  Eye,
  FileArchive,
  History,
  Layers,
  Lock,
  Pencil,
  Printer,
  ShieldCheck,
  Stamp,
  Wrench,
  XCircle,
} from "lucide-react";
import AiDegradedModeBanner from "../components/AiDegradedModeBanner";
import AppLayout from "../components/AppLayout";
import ConfirmHandoffModal from "../components/ConfirmHandoffModal";
import GovernanceExceptionPanel from "../components/GovernanceExceptionPanel";
import RequestSupplementModal from "../components/RequestSupplementModal";
import ThreeLayerVerificationTable from "../components/ThreeLayerVerificationTable";
import VersionConflictBanner from "../components/VersionConflictBanner";
import {
  detectAiDegradedState,
  getQuarantinedItems,
  parseConflictError,
} from "../utils/conflictAndFallback";
import { buildFallbackThreeLayerFields } from "../utils/threeLayerFallback";
import {
  CompletenessStatusBadge,
  DocStatusBadge,
} from "../components/StatusBadge";
import {
  DISCLAIMER_TEXT,
  DOC_TYPE_META,
  REQUIRED_DOC_ORDER,
  STALE_REASON_META,
  normalizeDocStatus,
  normalizeDocType,
  normalizePageAnchor,
} from "../constants/statusCodes";
import { useAuth } from "../context/AuthContext";
import { useDossiers } from "../context/DossierContext";
import { useToast } from "../context/ToastContext";
import {
  createDossierException,
  createGovernanceException,
  decideDossierException,
  decideGovernanceException,
  downloadEvidenceZip,
  getExtractedFields,
  listDossierExceptions,
  listGovernanceExceptions,
  sealDossierSnapshot,
  upsertAiFields,
  verifyExtractedFields,
} from "../services/dossierApi";

const DocumentPreviewCanvas = lazy(() => import("../components/DocumentPreviewCanvas"));

function formatDateTimeVi(isoStr) {
  if (!isoStr) return "Chưa có thời điểm ghi nhận";
  const dt = new Date(isoStr);
  if (Number.isNaN(dt.getTime())) return isoStr;
  return new Intl.DateTimeFormat("vi-VN", {
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
  }).format(dt);
}

function guessDocTypeFromName(name = "") {
  const normalized = String(name)
      .normalize("NFD")
      .replace(/[\u0300-\u036f]/g, "")
      .replace(/đ/g, "d")
      .replace(/Đ/g, "d")
      .toLowerCase()
      .replace(/[\s_-]+/g, "");

  if (
      normalized.includes("cccd") ||
      normalized.includes("cmnd") ||
      normalized.includes("cancuoc") ||
      normalized.includes("chungminh") ||
      normalized.includes("nationalid") ||
      normalized.includes("idcard")
  ) {
    return "NATIONAL_ID";
  }
  if (
      normalized.includes("hopdong") ||
      normalized.includes("hdld") ||
      normalized.includes("laodong") ||
      normalized.includes("labor") ||
      normalized.includes("contract")
  ) {
    return "LABOR_CONTRACT";
  }
  if (
      normalized.includes("saoke") ||
      normalized.includes("luong") ||
      normalized.includes("statement") ||
      normalized.includes("payslip") ||
      normalized.includes("bankstatement")
  ) {
    return "BANK_STATEMENT";
  }
  if (
      normalized.includes("dondangky") ||
      normalized.includes("dondenghi") ||
      normalized.includes("dondeghi") ||
      normalized.includes("donvay") ||
      normalized.includes("dangkyvay") ||
      normalized.includes("denghivay") ||
      normalized.includes("loanapplication") ||
      normalized.includes("loan")
  ) {
    return "LOAN_APPLICATION";
  }
  return "UNKNOWN";
}

function resolveEffectiveDocType(doc) {
  if (!doc) return "UNKNOWN";
  const overrideOrAi = normalizeDocType(doc.reviewerOverrideDocType ?? doc.docType);
  if (overrideOrAi && overrideOrAi !== "UNKNOWN") {
    return overrideOrAi;
  }
  return guessDocTypeFromName(doc.fileName);
}

function getDocumentReason(doc, status) {
  if (typeof doc.reason === "string" && doc.reason.trim()) {
    return doc.reason.trim();
  }
  if (status === "VALID") {
    return "Tài liệu đã được đánh giá hợp lệ.";
  }
  if (status === "PENDING") {
    return "Đang chờ kết quả kiểm tra tài liệu.";
  }
  return "Chưa có thông tin chi tiết về lỗi.";
}

function safeEvidenceName(id) {
  return id.replace(/\d{9,}/g, (digits) => {
    if (digits.length > 24) return "XXXX";
    const left = digits.length === 9 ? 2 : digits.length <= 12 ? 3 : 4;
    const right = digits.length === 9 ? 2 : digits.length === 10 ? 3 : 4;
    return digits.slice(0, left) + "XXXX" + digits.slice(-right);
  });
}

function resolveFallbackFileId(fieldKey, documents = []) {
  const key = String(fieldKey || "").trim();
  for (const doc of documents) {
    const fid = doc?.fileId;
    if (fid && key.startsWith(`${fid}_`)) {
      return fid;
    }
  }
  return documents[0]?.fileId || null;
}

export default function ReviewWorkspacePage() {
  const { applicationId } = useParams();
  const navigate = useNavigate();
  const { user } = useAuth();
  const { showToast } = useToast();
  const {
    getDossier,
    fetchDossierDetail,
    confirmHandoff,
    requestSupplement,
    reviewDocument,
    exportEvidence,
    reopenReview,
  } = useDossiers();

  const dossier = getDossier(applicationId) || null;

  const [selectedFileId, setSelectedFileId] = useState(null);
  const [currentPage, setCurrentPage] = useState(1);
  const [actualPageCounts, setActualPageCounts] = useState({});
  const [highlightPulse, setHighlightPulse] = useState(false);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [supplementOpen, setSupplementOpen] = useState(false);
  const [actionSuccessMsg, setActionSuccessMsg] = useState("");
  const [confirmOperationId, setConfirmOperationId] = useState(null);
  const [exporting, setExporting] = useState(false);
  const [editingFileId, setEditingFileId] = useState(null);
  const [editDocType, setEditDocType] = useState("");
  const [editPage, setEditPage] = useState("");
  const [editDecision, setEditDecision] = useState("ACCEPTED");
  const [editNote, setEditNote] = useState("");
  const [savingReview, setSavingReview] = useState(false);
  const [exceptions, setExceptions] = useState([]);
  const [showExForm, setShowExForm] = useState(false);
  const [exDocType, setExDocType] = useState("LABOR_CONTRACT");
  const [exBasis, setExBasis] = useState("");
  const [exDays, setExDays] = useState(14);
  const [savingEx, setSavingEx] = useState(false);
  const [staleAffectedChecked, setStaleAffectedChecked] = useState(false);
  const [reopeningReview, setReopeningReview] = useState(false);
  const [activeLeftTab, setActiveLeftTab] = useState("checklist");
  const [extractedFields, setExtractedFields] = useState([]);
  const [loadingFields, setLoadingFields] = useState(false);
  const [savingFields, setSavingFields] = useState(false);
  const [govExceptions, setGovExceptions] = useState([]);
  const [savingGovEx, setSavingGovEx] = useState(false);
  const [sealingSnapshot, setSealingSnapshot] = useState(false);
  const [snapshotHash, setSnapshotHash] = useState(null);
  const [versionConflict, setVersionConflict] = useState(null);
  const [reloadingLatest, setReloadingLatest] = useState(false);
  const [fieldsError, setFieldsError] = useState(null);
  const [manualFallbackEnabled, setManualFallbackEnabled] = useState(false);
  const [manualEffortMinutes, setManualEffortMinutes] = useState(5);
  const [pendingElapsedSeconds, setPendingElapsedSeconds] = useState(0);

  const isAlreadyReady =
      dossier?.completenessStatus === "READY_FOR_CREDIT_REVIEW";

  useEffect(() => {
    setConfirmOperationId(null);
  }, [applicationId, dossier?.version]);

  useEffect(() => {
    if (!applicationId || !confirmOperationId || isAlreadyReady) {
      return undefined;
    }
    let polls = 0;
    const timer = window.setInterval(async () => {
      polls += 1;
      try {
        await fetchDossierDetail(applicationId);
      } catch {
        // Ignore transient polling errors
      }
      if (polls >= 15) {
        window.clearInterval(timer);
        setConfirmOperationId(null);
      }
    }, 3000);
    return () => window.clearInterval(timer);
  }, [applicationId, confirmOperationId, isAlreadyReady, fetchDossierDetail]);

  useEffect(() => {
    if (isAlreadyReady && confirmOperationId) {
      setConfirmOperationId(null);
      setActionSuccessMsg(
          `Đã xác nhận bàn giao hồ sơ ${applicationId} thành công (READY_FOR_CREDIT_REVIEW).`
      );
    }
  }, [isAlreadyReady, confirmOperationId, applicationId]);

  const displayThreeLayerFields = useMemo(() => {
    if (Array.isArray(extractedFields) && extractedFields.length > 0) {
      return extractedFields;
    }
    return buildFallbackThreeLayerFields(dossier);
  }, [extractedFields, dossier]);

  const captureConflict = (err) => {
    const parsed = parseConflictError(err);
    if (parsed.isVersionConflict) {
      setVersionConflict(parsed);
    }
    return parsed;
  };

  useEffect(() => {
    setStaleAffectedChecked(false);
    setManualFallbackEnabled(false);
    setManualEffortMinutes(5);
    setPendingElapsedSeconds(0);
    setVersionConflict(null);
  }, [applicationId, dossier?.version]);

  const hasPendingOcr = useMemo(
      () =>
          Boolean(
              dossier?.documents?.length &&
              dossier.documents.some(
                  (doc) => normalizeDocStatus(doc.status) === "PENDING"
              )
          ),
      [dossier]
  );

  const fieldRequest = useRef(0);
  const fieldScope = useRef(0);
  const loadExtractedFields = async () => {
    if (!applicationId || !dossier?.version) return [];
    const request = ++fieldRequest.current;
    setLoadingFields(true);
    try {
      const data = await getExtractedFields(applicationId, dossier.version);
      if (request !== fieldRequest.current) return [];
      const list = Array.isArray(data) ? data : [];
      setExtractedFields(list);
      setFieldsError(null);
      return list;
    } catch (err) {
      if (request === fieldRequest.current) setFieldsError(err);
      return [];
    } finally {
      if (request === fieldRequest.current) setLoadingFields(false);
    }
  };

  const loadGovExceptions = async () => {
    if (!applicationId) return;
    try {
      const data = await listGovernanceExceptions(applicationId);
      setGovExceptions(Array.isArray(data) ? data : []);
    } catch {
      try {
        const legacy = await listDossierExceptions(applicationId);
        setGovExceptions(Array.isArray(legacy) ? legacy : []);
      } catch {
        setGovExceptions([]);
      }
    }
  };

  const handleReloadLatestVersion = async () => {
    if (!applicationId || reloadingLatest) return;
    setReloadingLatest(true);
    try {
      await fetchDossierDetail(applicationId);
      await Promise.all([loadExtractedFields(), loadGovExceptions()]);
      setVersionConflict(null);
      setPendingElapsedSeconds(0);
      showToast(
          "Đã đồng bộ phiên bản mới nhất",
          `Dữ liệu hồ sơ ${applicationId} đã được cập nhật từ Backend.`,
          "success"
      );
    } catch (err) {
      showToast(
          "Không thể tải lại hồ sơ",
          err?.response?.data?.detail || err?.message || "Vui lòng thử lại.",
          "error"
      );
    } finally {
      setReloadingLatest(false);
    }
  };

  useEffect(() => {
    setExtractedFields([]);
    setLoadingFields(false);
    setFieldsError(null);
    loadGovExceptions();
    return () => {
      fieldScope.current++;
      fieldRequest.current++;
    };
  }, [applicationId, dossier?.version]);

  useEffect(() => {
    loadExtractedFields();
  }, [applicationId, dossier?.version, hasPendingOcr]);

  const handleSaveThreeLayer = async (decisions) => {
    if (!dossier || !decisions?.length || savingFields) return;
    const scope = fieldScope.current;
    setSavingFields(true);
    try {
      const existingByKey = new Map(
          (Array.isArray(extractedFields) ? extractedFields : []).map((f) => [
            String(f.fieldKey || "").trim(),
            f,
          ])
      );
      const fallbackByKey = new Map(
          (Array.isArray(displayThreeLayerFields) ? displayThreeLayerFields : []).map((f) => [
            String(f.fieldKey || "").trim(),
            f,
          ])
      );
      const docs = dossier.documents || [];

      const missingDrafts = decisions
          .filter((d) => d && d.fieldKey && !existingByKey.has(String(d.fieldKey).trim()))
          .map((d) => {
            const key = String(d.fieldKey).trim();
            const fallbackItem = fallbackByKey.get(key) || {};
            const fileId = fallbackItem.fileId || resolveFallbackFileId(key, docs);
            const matchedDoc = docs.find((doc) => doc.fileId === fileId);
            const docType =
                fallbackItem.docType ||
                (matchedDoc ? resolveEffectiveDocType(matchedDoc) : "NATIONAL_ID");
            const fieldName =
                fileId && key.startsWith(`${fileId}_`)
                    ? key.slice(fileId.length + 1)
                    : fallbackItem.fieldLabel || key;

            return {
              fileId,
              docType: docType && docType !== "UNKNOWN" ? docType : "NATIONAL_ID",
              fieldKey: key,
              fieldLabel: fallbackItem.fieldLabel || fieldName,
              rawValue: fallbackItem.rawValue ?? "",
              normalizedValue: fallbackItem.normalizedValue ?? d.verifiedValue ?? "",
              pageNumber: fallbackItem.pageNumber ?? 1,
              confidence:
                  typeof fallbackItem.confidence === "number"
                      ? fallbackItem.confidence
                      : 0.5,
            };
          });

      let latestServerFields = Array.isArray(extractedFields) ? extractedFields : [];
      if (missingDrafts.length > 0) {
        await upsertAiFields(dossier.applicationId, {
          dossierVersion: dossier.version,
          fields: missingDrafts,
        });
        if (scope !== fieldScope.current) return;
        latestServerFields = await loadExtractedFields();
        if (scope !== fieldScope.current) return;
      }

      const revisionByKey = new Map(
          latestServerFields.map((f) => [String(f.fieldKey || "").trim(), f.fieldRevision ?? 0])
      );

      const normalizedDecisions = decisions.map((d) => {
        const key = String(d.fieldKey).trim();
        return {
          ...d,
          fieldKey: key,
          expectedFieldRevision:
              revisionByKey.has(key) ? revisionByKey.get(key) : (d.expectedFieldRevision ?? 0),
        };
      });

      const updated = await verifyExtractedFields(dossier.applicationId, {
        dossierVersion: dossier.version,
        fields: normalizedDecisions,
      });
      if (scope !== fieldScope.current) return;
      if (Array.isArray(updated)) {
        const changes = new Map(updated.map((field) => [field.fieldKey, field]));
        setExtractedFields((current) => {
          if (!current || current.length === 0) return updated;
          return current.map((field) => changes.get(field.fieldKey) ?? field);
        });
        if (loadingFields) await loadExtractedFields();
      } else {
        await loadExtractedFields();
      }
      setVersionConflict(null);
      showToast(
          "Đã lưu xác minh 3 lớp",
          `Đã cập nhật ${decisions.length} trường dữ liệu (Lớp 3 - Verified).`,
          "success"
      );
    } catch (err) {
      const conflict = captureConflict(err);
      showToast(
          conflict.isVersionConflict
              ? "Xung đột phiên bản (409)"
              : "Không thể lưu xác minh 3 lớp",
          conflict.isConflict
              ? conflict.message
              : err?.response?.data?.detail ||
              err?.message ||
              "Vui lòng kiểm tra quyền truy cập.",
          "error"
      );
    } finally {
      setSavingFields(false);
    }
  };

  const handleJumpToField = (field) => {
    if (!dossier) return;
    const docs = dossier.documents || [];
    const targetDoc =
        docs.find((d) => d.fileId === field.fileId) ||
        docs.find(
            (d) =>
                normalizeDocType(d.docType) === normalizeDocType(field.docType)
        ) ||
        docs[0];
    if (!targetDoc) return;
    setSelectedFileId(targetDoc.fileId);
    setCurrentPage(field.pageNumber > 0 ? field.pageNumber : 1);
    setHighlightPulse(true);
    window.setTimeout(() => setHighlightPulse(false), 1400);
  };

  const handleCreateGovException = async ({ exceptionType, justification }) => {
    if (!dossier || savingGovEx) return false;
    setSavingGovEx(true);
    try {
      await createGovernanceException(dossier.applicationId, {
        dossierVersion: dossier.version,
        exceptionType,
        justification,
      });
      await loadGovExceptions();
      showToast(
          "Đã gửi đề xuất ngoại lệ (Cấp 1 - Maker)",
          "Đang chờ tài khoản Checker khác phê duyệt theo quy tắc 2 cấp.",
          "success"
      );
      return true;
    } catch (err) {
      const conflict = captureConflict(err);
      showToast(
          conflict.isVersionConflict
              ? "Xung đột phiên bản (409)"
              : "Không thể tạo đề xuất ngoại lệ",
          conflict.isConflict
              ? conflict.message
              : err?.response?.data?.detail ||
              err?.message ||
              "Vui lòng kiểm tra lại.",
          "error"
      );
      return false;
    } finally {
      setSavingGovEx(false);
    }
  };

  const handleDecideGovException = async (
      exceptionId,
      { decision, comment }
  ) => {
    if (!dossier || savingGovEx) return;
    setSavingGovEx(true);
    try {
      await decideGovernanceException(dossier.applicationId, exceptionId, {
        decision,
        comment,
      });
      await loadGovExceptions();
      showToast(
          decision === "APPROVED"
              ? "Checker đã phê duyệt ngoại lệ"
              : "Checker đã từ chối ngoại lệ",
          "Quyết định 2 cấp và lịch sử kiểm toán đã được ghi nhận.",
          decision === "APPROVED" ? "success" : "warning"
      );
    } catch (err) {
      const conflict = captureConflict(err);
      showToast(
          conflict.isVersionConflict
              ? "Xung đột phiên bản / Ngoại lệ (409)"
              : "Không thể phê duyệt ngoại lệ",
          conflict.isConflict
              ? conflict.message
              : err?.response?.data?.detail ||
              err?.message ||
              "Chỉ tài khoản Checker khác Maker mới có quyền.",
          "error"
      );
    } finally {
      setSavingGovEx(false);
    }
  };

  const handleDownloadZip = async () => {
    if (!dossier || exporting || exportLocked) return;
    setExporting(true);
    try {
      const blob = await downloadEvidenceZip(
          dossier.applicationId,
          dossier.version
      );
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `EvidenceBundle_${safeEvidenceName(
          dossier.applicationId
      )}_v${dossier.version}.zip`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      URL.revokeObjectURL(url);
      showToast(
          "Đã tải gói bằng chứng (.ZIP)",
          `Gồm JSON Manifest, CSV an toàn công thức và biên bản báo cáo cho ${dossier.applicationId}.`,
          "success"
      );
    } catch (err) {
      showToast(
          "Không thể tải gói bằng chứng .ZIP",
          err?.response?.data?.detail || err?.message || "Vui lòng thử lại.",
          "error"
      );
    } finally {
      setExporting(false);
    }
  };

  const handleSealSnapshot = async () => {
    if (!dossier || sealingSnapshot || incompleteBatch || isStale) return;
    setSealingSnapshot(true);
    try {
      const res = await sealDossierSnapshot(
          dossier.applicationId,
          dossier.version
      );
      setSnapshotHash(res?.snapshotSha256 || res?.manifestSha256 || "SEALED");
      showToast(
          "Đã niêm phong bản chụp hồ sơ",
          res?.snapshotSha256
              ? `SHA-256: ${res.snapshotSha256.slice(0, 18)}…`
              : "Bản chụp hồ sơ đã được chứng thực toàn vẹn.",
          "success"
      );
    } catch (err) {
      const conflict = captureConflict(err);
      const sealErrorTitle = conflict.isVersionConflict
          ? "Xung đột phiên bản khi niêm phong (409)"
          : conflict.code === "UNVERIFIED_FIELDS_REMAINING"
              ? "Chưa hoàn tất xác minh 3 lớp"
              : "Chưa thể niêm phong bản chụp";
      showToast(
          sealErrorTitle,
          conflict.isConflict
              ? conflict.message
              : err?.response?.data?.detail ||
              err?.message ||
              "Cần hoàn tất xác minh các trường dữ liệu 3 lớp trước khi niêm phong.",
          "error"
      );
    } finally {
      setSealingSnapshot(false);
    }
  };

  const loadExceptions = async () => {
    if (!applicationId) return;
    try {
      const list = await listDossierExceptions(applicationId);
      setExceptions(Array.isArray(list) ? list : []);
    } catch {
      // Ignore if endpoint unavailable
    }
  };

  useEffect(() => {
    loadExceptions();
  }, [applicationId]);

  const handleCreateException = async (e) => {
    e.preventDefault();
    if (!exBasis.trim() || savingEx) return;
    setSavingEx(true);
    try {
      await createDossierException(applicationId, {
        docType: exDocType,
        basis: exBasis.trim(),
        expiryDays: Number(exDays) || 14,
      });
      setExBasis("");
      setShowExForm(false);
      await loadExceptions();
      showToast(
          "Đã tạo đề xuất ngoại lệ",
          "Đề xuất đang chờ Reviewer khác phê duyệt (Maker-Checker).",
          "success"
      );
    } catch (err) {
      if (captureConflict(err).isConflict) return;
      showToast(
          "Không thể tạo ngoại lệ",
          err?.response?.data?.detail ||
          err?.message ||
          "Vui lòng kiểm tra lại.",
          "error"
      );
    } finally {
      setSavingEx(false);
    }
  };

  const handleDecideException = async (exceptionId, decision) => {
    if (savingEx) return;
    setSavingEx(true);
    try {
      await decideDossierException(applicationId, exceptionId, {
        decision,
        note:
            decision === "APPROVED"
                ? "Đã phê duyệt ngoại lệ trong phạm vi cho phép."
                : "Từ chối đề xuất ngoại lệ.",
      });
      await loadExceptions();
      showToast(
          decision === "APPROVED" ? "Đã phê duyệt ngoại lệ" : "Đã từ chối ngoại lệ",
          "Trạng thái ngoại lệ và Audit Log đã được cập nhật.",
          decision === "APPROVED" ? "success" : "warning"
      );
    } catch (err) {
      if (captureConflict(err).isConflict) return;
      showToast(
          "Không thể phê duyệt ngoại lệ",
          err?.response?.data?.detail || err?.message || "Không đủ quyền.",
          "error"
      );
    } finally {
      setSavingEx(false);
    }
  };

  useEffect(() => {
    if (applicationId) {
      fetchDossierDetail(applicationId).catch(() => {});
    }
  }, [applicationId]);

  const quarantineInfo = useMemo(
      () => getQuarantinedItems(dossier),
      [dossier]
  );

  useEffect(() => {
    if (!hasPendingOcr || quarantineInfo.hasQuarantined) {
      setPendingElapsedSeconds(0);
      return undefined;
    }
    const secTimer = window.setInterval(() => {
      setPendingElapsedSeconds((s) => s + 1);
    }, 1000);
    return () => window.clearInterval(secTimer);
  }, [hasPendingOcr, quarantineInfo.hasQuarantined]);

  const aiDegradedState = useMemo(
      () =>
          detectAiDegradedState({
            dossier,
            fieldsError,
            pendingElapsedSeconds,
            manualOverride: manualFallbackEnabled,
          }),
      [dossier, fieldsError, pendingElapsedSeconds, manualFallbackEnabled]
  );

  useEffect(() => {
    if (!applicationId || !hasPendingOcr || quarantineInfo.hasQuarantined) {
      return undefined;
    }
    const timer = window.setInterval(() => {
      fetchDossierDetail(applicationId).catch(() => {});
    }, 3000);
    return () => window.clearInterval(timer);
  }, [applicationId, hasPendingOcr, quarantineInfo.hasQuarantined]);

  const checklistItems = useMemo(() => {
    if (!dossier) return [];

    const docs = dossier.documents || [];
    const getPageCount = (doc) => {
      const key = JSON.stringify([
        dossier.applicationId,
        dossier.version,
        doc.fileId,
        doc.fileHashSha256,
      ]);
      return actualPageCounts[key] ?? doc.pageCount;
    };

    const byType = new Map();
    const extras = [];

    docs.forEach((doc) => {
      const effectiveType = resolveEffectiveDocType(doc);
      if (
          REQUIRED_DOC_ORDER.includes(effectiveType) &&
          !byType.has(effectiveType)
      ) {
        byType.set(effectiveType, doc);
      } else {
        extras.push(doc);
      }
    });

    const ordered = REQUIRED_DOC_ORDER.map((typeCode) => {
      const doc = byType.get(typeCode);
      const meta = DOC_TYPE_META[typeCode];

      if (!doc) {
        return {
          key: typeCode,
          title: meta.title,
          docType: typeCode,
          status: "MISSING_DOCUMENT",
          reason: `Khách hàng chưa tải lên tệp ${meta.shortTitle}.`,
          pageAnchor: null,
          document: null,
        };
      }

      const status = normalizeDocStatus(doc.status);

      return {
        key: doc.fileId,
        title: meta.title,
        docType: typeCode,
        status,
        reason: getDocumentReason(doc, status),
        pageAnchor: normalizePageAnchor(doc.pageAnchor, getPageCount(doc)),
        document: doc,
      };
    });

    const finalItems = [...ordered];

    extras.forEach((doc, idx) => {
      const status = normalizeDocStatus(doc.status);
      const docType = resolveEffectiveDocType(doc);

      finalItems.push({
        key: doc.fileId || `extra-${idx}`,
        title:
            docType === "UNKNOWN"
                ? status === "PENDING"
                    ? `Đang phân loại AI: ${doc.fileName}`
                    : `Chưa phân loại: ${doc.fileName}`
                : `Tài liệu bổ sung: ${doc.fileName}`,
        docType,
        status,
        reason: getDocumentReason(doc, status),
        pageAnchor: normalizePageAnchor(doc.pageAnchor, doc.pageCount),
        document: doc,
      });
    });

    return finalItems;
  }, [dossier, actualPageCounts]);

  useEffect(() => {
    if (!checklistItems.length) return;
    const errorItem = checklistItems.find(
        (i) => i.document && i.status !== "VALID" && i.status !== "PENDING"
    );
    const initial =
        errorItem || checklistItems.find((i) => i.document) || null;
    if (initial?.document) {
      setSelectedFileId(initial.document.fileId);
      setCurrentPage(
          initial.status !== "VALID" && initial.status !== "PENDING"
              ? initial.pageAnchor ?? 1
              : 1
      );
    }
  }, [dossier?.applicationId, dossier?.version]);

  if (!dossier) {
    return (
        <AppLayout>
          <div className="bg-white border border-[#E2E8F0] rounded-[12px] p-10 text-center flex flex-col items-center gap-3">
            <p className="text-[15px] font-semibold text-[#0F172A]">
              Không tìm thấy hồ sơ {applicationId}
            </p>
            <button
                type="button"
                onClick={() => navigate("/admin/dashboard")}
                className="px-4 py-2 rounded-[8px] bg-[#0284C7] text-white text-[13px] font-semibold"
            >
              Quay lại Danh sách hồ sơ
            </button>
          </div>
        </AppLayout>
    );
  }

  const activeDoc =
      (dossier.documents || []).find((d) => d.fileId === selectedFileId) ||
      dossier.documents?.[0] ||
      null;

  const validCount = checklistItems.filter(
      (i) =>
          REQUIRED_DOC_ORDER.includes(i.docType) &&
          !String(i.title || "").startsWith("Tài liệu bổ sung:") &&
          (i.status === "VALID" || i.document?.reviewerDecision === "ACCEPTED")
  ).length;

  const pendingCount = checklistItems.filter(
      (i) =>
          i.status === "PENDING" && i.document?.reviewerDecision !== "ACCEPTED"
  ).length;

  const issueCount = checklistItems.filter(
      (i) =>
          i.status !== "VALID" &&
          i.status !== "PENDING" &&
          i.document?.reviewerDecision !== "ACCEPTED"
  ).length;

  const handleJumpToPage = (item) => {
    if (!item.document) return;

    const hasError = item.status !== "VALID" && item.status !== "PENDING";
    const targetPage = hasError ? item.pageAnchor : null;

    setSelectedFileId(item.document.fileId);
    setCurrentPage(targetPage ?? 1);

    setHighlightPulse(targetPage !== null);

    if (targetPage !== null) {
      window.setTimeout(() => setHighlightPulse(false), 1400);
    }
  };

  const handleConfirmHandoff = async (note) => {
    setActionSuccessMsg("");
    try {
      const result = await confirmHandoff(dossier.applicationId, {
        reviewerName: user?.fullName || "Alex Morgan",
        note: aiDegradedState.isDegraded
            ? `${note} [Degraded Mode · Manual Fallback · +${manualEffortMinutes} phút]`
            : note,
      });

      setVersionConflict(null);
      if (result?.state === "COMPLETED") {
        setConfirmOperationId(null);
        const msg = `Đã xác nhận bàn giao hồ sơ ${dossier.applicationId} thành công`;
        setActionSuccessMsg(msg);
        showToast("Bàn giao tín dụng thành công", msg, "success");
        return;
      }

      if (result?.httpStatus === 202) {
        const opId = result?.operationId || result?.id || "pending";
        setConfirmOperationId(opId);
        const msg =
            `Camunda 8.5 đã tiếp nhận yêu cầu xác nhận hồ sơ ${dossier.applicationId}. ` +
            `Trạng thái: ${result.state || "PENDING"}. Hệ thống đang hoàn tất tác vụ.`;
        setActionSuccessMsg(msg);
        showToast("Đã tiếp nhận xác nhận Camunda (202)", msg, "info");
        return;
      }

      throw new Error("Phản hồi xác nhận từ Backend không hợp lệ.");
    } catch (err) {
      captureConflict(err);
      throw err;
    }
  };

  const handleRequestSupplement = async (reason) => {
    const missingDocuments = checklistItems
        .filter(
            (i) =>
                i.status !== "VALID" && i.document?.reviewerDecision !== "ACCEPTED"
        )
        .map((i) => i.docType);
    try {
      await requestSupplement(dossier.applicationId, {
        reviewerName: user?.fullName || "Alex Morgan",
        reason,
        missingDocuments,
      });
    } catch (err) {
      if (captureConflict(err).isConflict) setSupplementOpen(false);
      throw err;
    }
    const msg = `Đã gửi yêu cầu bổ sung cho hồ sơ ${dossier.applicationId} (INCOMPLETE).`;
    setActionSuccessMsg(msg);
    showToast("Đã gửi yêu cầu bổ sung", msg, "warning");
  };

  const isIncomplete = dossier.completenessStatus === "INCOMPLETE";
  const incompleteBatch = hasBlockedInput(dossier);
  const isStale =
      dossier.completenessStatus === "STALE" ||
      dossier.reopenRequiredConfirmation;
  const staleHandoff = isStale || dossier.readinessStale;
  const exportLocked = incompleteBatch || staleHandoff;
  const staleMeta = dossier.staleReasonCode
      ? STALE_REASON_META[dossier.staleReasonCode]
      : null;

  const handleReopenFromStale = async () => {
    if (incompleteBatch || !staleAffectedChecked || reopeningReview) return;
    setReopeningReview(true);
    setActionSuccessMsg("");
    try {
      await reopenReview(dossier.applicationId, {
        affectedSectionConfirmed: true,
        expectedVersion: dossier.version,
        reviewerName: user?.fullName || "Alex Morgan",
        note: `Đã kiểm tra lại phần bị ảnh hưởng (${
            (dossier.affectedDocumentTypes || []).join(", ") || "toàn bộ hồ sơ"
        }) sau sự kiện ${dossier.staleReasonCode || "STALE"}.`,
        verifiedDocumentTypes: dossier.affectedDocumentTypes || [],
      });
      setStaleAffectedChecked(false);
      const msg = `Đã mở lại lượt rà soát cho hồ sơ ${dossier.applicationId} (v${dossier.version}).`;
      setActionSuccessMsg(msg);
      showToast("Đã mở lại rà soát", msg, "info");
    } catch (err) {
      if (captureConflict(err).isConflict) return;
      showToast(
          "Không thể mở lại rà soát",
          err?.response?.data?.detail || err?.message || "Vui lòng thử lại.",
          "error"
      );
    } finally {
      setReopeningReview(false);
    }
  };

  const handleSelectTabDocument = (doc, targetPage = 1) => {
    setSelectedFileId(doc.fileId);
    setCurrentPage(targetPage || 1);
  };

  const handleExportJson = async () => {
    if (!dossier || exporting || exportLocked) return;
    setExporting(true);
    try {
      const pkg = await exportEvidence(dossier.applicationId);
      const blob = new Blob([JSON.stringify(pkg, null, 2)], {
        type: "application/json;charset=utf-8",
      });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `Evidence_${safeEvidenceName(
          dossier.applicationId
      )}_v${dossier.version}.json`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      URL.revokeObjectURL(url);
      showToast(
          "Đã xuất gói bằng chứng JSON",
          `Tệp Evidence_${safeEvidenceName(
              dossier.applicationId
          )}_v${dossier.version}.json đã được tải xuống.`,
          "success"
      );
    } catch (err) {
      showToast(
          "Không thể xuất gói bằng chứng",
          err?.response?.data?.detail || err?.message || "Vui lòng thử lại.",
          "error"
      );
    } finally {
      setExporting(false);
    }
  };

  const handlePrintEvidenceReport = async () => {
    if (!dossier || exporting || exportLocked) return;
    setExporting(true);
    try {
      const pkg = await exportEvidence(dossier.applicationId);
      const esc = (v) =>
          String(v ?? "")
              .replace(/&/g, "&amp;")
              .replace(/</g, "&lt;")
              .replace(/>/g, "&gt;");
      const docRows = (pkg.documents || [])
          .map(
              (d, i) => `<tr>
            <td>${i + 1}</td>
            <td>${esc(d.fileName)}<br/><small style="color:#64748b">SHA-256: ${esc((d.fileHashSha256 || "").slice(0, 16))}…</small></td>
            <td>${esc(d.effectiveDocType)}${d.reviewerOverrideDocType ? ` <small>(AI: ${esc(d.machineDocType)})</small>` : ""}</td>
            <td>${esc(d.machineStatus)} / Tr.${esc(d.pageAnchor || 1)}</td>
            <td>${esc(d.reviewerDecision || "Chưa ghi đè")}${d.reviewerNote ? `<br/><small>${esc(d.reviewerNote)}</small>` : ""}</td>
            <td>${esc(d.reason || "-")}</td>
          </tr>`
          )
          .join("");
      const auditRows = (pkg.auditTrail || [])
          .map(
              (a) =>
                  `<tr><td>${esc(formatDateTimeVi(a.createdAt))}</td><td><strong>${esc(a.action)}</strong></td><td>${esc(a.details)}</td></tr>`
          )
          .join("");
      const html = `<!doctype html><html lang="vi"><head><meta charset="utf-8"/>
        <title>Báo cáo bằng chứng ${esc(pkg.scope?.applicationId)}</title>
        <style>
          body{font-family:Segoe UI,Arial,sans-serif;color:#0f172a;padding:28px;font-size:12px;line-height:1.5}
          h1{font-size:20px;margin:0 0 4px} .meta{color:#475569;margin-bottom:16px}
          .banner{background:#fef3c7;border:1px solid #f59e0b;padding:10px 12px;border-radius:6px;margin:12px 0;font-size:11px}
          table{width:100%;border-collapse:collapse;margin:12px 0 20px}
          th,td{border:1px solid #cbd5e1;padding:6px 8px;text-align:left;vertical-align:top}
          th{background:#f1f5f9;font-weight:600}
        </style></head><body>
        <h1>BÁO CÁO BẰNG CHỨNG TÍNH ĐẦY ĐỦ HỒ SƠ VAY</h1>
        <div class="meta">Mã hồ sơ: <strong>${esc(pkg.scope?.applicationId)}</strong> · Người vay: <strong>${esc(pkg.scope?.applicantName)}</strong> · Phiên bản: <strong>v${esc(pkg.scope?.dossierVersion)}</strong> · Trạng thái: <strong>${esc(pkg.scope?.completenessStatus)}</strong>${pkg.scope?.readinessStale ? " · <strong style='color:#b45309'>STALE (Cần rà soát lại)</strong>" : ""}<br/>
        Mã xuất: ${esc(pkg.exportMetadata?.exportId)} · Thời điểm xuất: ${esc(formatDateTimeVi(pkg.exportMetadata?.exportedAt))} · Người xuất: ${esc(pkg.exportMetadata?.exportedBy)} · Policy: v${esc(pkg.exportMetadata?.policyVersion)}</div>
        <div class="banner"><strong>Lưu ý pháp lý (RFP):</strong> ${esc(pkg.exportMetadata?.disclaimer)}</div>
        <h3>1. Danh mục chứng từ & Đối chiếu AI / Cán bộ</h3>
        <table><thead><tr><th>#</th><th>Tệp & SHA-256</th><th>Loại giấy tờ</th><th>AI / Trang</th><th>Cán bộ duyệt</th><th>Ghi chú AI</th></tr></thead><tbody>${docRows}</tbody></table>
        <h3>2. Nhật ký kiểm toán (Audit Trail)</h3>
        <table><thead><tr><th>Thời gian</th><th>Sự kiện</th><th>Chi tiết</th></tr></thead><tbody>${auditRows}</tbody></table>
        </body></html>`;
      const win = window.open("", "_blank", "width=1024,height=768");
      if (win) {
        win.document.open();
        win.document.write(html);
        win.document.close();
        win.focus();
        win.print();
      }
    } catch (err) {
      showToast(
          "Không thể tạo báo cáo in",
          err?.response?.data?.detail || err?.message || "Vui lòng thử lại.",
          "error"
      );
    } finally {
      setExporting(false);
    }
  };

  const openInlineReview = (doc) => {
    setEditingFileId(doc.fileId);
    const type = resolveEffectiveDocType(doc);
    setEditDocType(type === "UNKNOWN" ? "" : type || "");
    setEditPage(doc.reviewerPageAnchor ? String(doc.reviewerPageAnchor) : "");
    setEditDecision(doc.reviewerDecision || "ACCEPTED");
    setEditNote(doc.reviewerNote || "");
  };

  const resolveQuickAcceptPage = (item) => {
    const doc = item.document;
    const pages = doc?.pages || [];
    if (!pages.length) {
      return Number(doc?.reviewerPageAnchor || item.pageAnchor || 1);
    }
    const validPage = (val) => {
      const n = Number(val);
      return Number.isInteger(n) && pages.some((p) => Number(p.number) === n)
          ? n
          : null;
    };
    if (activeDoc?.fileId === doc.fileId) {
      const viewing = validPage(currentPage);
      if (viewing) return viewing;
    }
    return (
        validPage(doc.reviewerPageAnchor) ||
        validPage(item.pageAnchor) ||
        Number(pages[0].number)
    );
  };

  const handleQuickAccept = (item) => {
    const doc = item.document;
    if (!doc) return;
    const aiType = normalizeDocType(doc.docType);
    const effectiveType = resolveEffectiveDocType(doc);

    if (!effectiveType || effectiveType === "UNKNOWN") {
      openInlineReview(doc);
      setEditDecision("ACCEPTED");
      setEditNote(
          doc.reviewerDecision !== "REJECTED" && doc.reviewerNote
              ? doc.reviewerNote
              : "Cán bộ xác nhận chứng từ đạt yêu cầu."
      );
      return;
    }

    handleSaveInlineReview(doc, {
      decision: "ACCEPTED",
      reviewerPageAnchor: resolveQuickAcceptPage(item),
      overrideDocType:
          doc.reviewerOverrideDocType ||
          (aiType === "UNKNOWN" ? effectiveType : null),
      note:
          doc.reviewerDecision !== "REJECTED" && doc.reviewerNote
              ? doc.reviewerNote
              : "Cán bộ xác nhận chứng từ đạt yêu cầu.",
    });
  };

  const handleUndoConfirm = async (item) => {
    const doc = item.document;
    if (!dossier || !doc?.fileId || savingReview) return;
    setSavingReview(true);
    try {
      await reviewDocument(dossier.applicationId, doc.fileId, {
        decision: null,
        overrideDocType: doc.reviewerOverrideDocType || null,
        reviewerPageAnchor: null,
        note: "",
      });
      setEditingFileId(null);
      setVersionConflict(null);
      showToast(
          "Đã hủy xác nhận",
          `Tệp ${doc.fileName} đã quay về trạng thái AI đề xuất.`,
          "info"
      );
    } catch (err) {
      const conflict = captureConflict(err);
      showToast(
          conflict.isConflict
              ? "Xung đột phiên bản (409)"
              : "Chưa thể hủy xác nhận",
          conflict.isConflict
              ? conflict.message
              : err?.response?.data?.detail ||
              err?.message ||
              "Backend chưa hỗ trợ đưa quyết định về trạng thái trống (null).",
          "error"
      );
    } finally {
      setSavingReview(false);
    }
  };

  const handleSaveInlineReview = async (doc, overridePayload) => {
    if (!dossier || !doc?.fileId || savingReview) return;
    setSavingReview(true);
    try {
      const aiType = normalizeDocType(doc.docType);
      const basePayload = overridePayload || {
        decision: editDecision,
        overrideDocType:
            editDocType && editDocType !== aiType ? editDocType : null,
        reviewerPageAnchor: editPage ? Number(editPage) : null,
        note: editNote,
      };
      const finalNote = aiDegradedState.isDegraded
          ? `${basePayload.note || "Rà soát thủ công khi AI gián đoạn."} [Degraded Mode · +${manualEffortMinutes} phút]`
          : basePayload.note;
      await reviewDocument(dossier.applicationId, doc.fileId, {
        ...basePayload,
        note: finalNote,
      });
      setEditingFileId(null);
      setVersionConflict(null);
      showToast(
          "Đã lưu kết quả rà soát",
          `Cập nhật xác minh cho tệp ${doc.fileName} (đã ghi Audit Log).`,
          "success"
      );
    } catch (err) {
      const conflict = captureConflict(err);
      showToast(
          conflict.isConflict
              ? "Xung đột phiên bản (409)"
              : "Không thể lưu rà soát chứng từ",
          conflict.isConflict
              ? conflict.message
              : err?.response?.data?.detail ||
              err?.message ||
              "Vui lòng thử lại.",
          "error"
      );
    } finally {
      setSavingReview(false);
    }
  };

  return (
      <AppLayout>
        <div className="flex flex-col gap-6 w-full max-w-[1600px] mx-auto">
          <nav className="flex items-center gap-2 text-[12px] text-[#64748B]">
            <button
                type="button"
                onClick={() => navigate("/admin/queue")}
                className="hover:text-[#0F172A]"
            >
              Hàng đợi xác minh
            </button>
            <ChevronRight className="size-3" />
            <span className="font-medium text-[#0F172A]">
            {dossier.applicationId}
          </span>
          </nav>

          <div className="flex flex-wrap items-center justify-between gap-4">
            <div className="flex flex-col gap-2.5">
              <h1 className="text-[26px] sm:text-[28px] font-semibold tracking-[-0.5px] text-[#0F172A]">
                {dossier.applicationId} - {dossier.applicantName}
              </h1>
              <div className="flex flex-wrap items-center gap-3">
                <CompletenessStatusBadge
                    status={dossier.completenessStatus}
                    role="OFFICER"
                />
                <span className="text-[12px] text-[#64748B]">
                Rà soát tính đầy đủ của hồ sơ vay · Phiên bản v{dossier.version}
              </span>
              </div>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <button
                  type="button"
                  onClick={() => setManualFallbackEnabled((v) => !v)}
                  title="Bật chế độ rà soát thủ công khi dịch vụ AI/OCR gián đoạn (OPS-01)"
                  className={`h-10 px-3 rounded-xl border text-[12px] font-semibold inline-flex items-center gap-1.5 transition-colors ${
                      aiDegradedState.isDegraded
                          ? "border-amber-300 bg-amber-50 text-amber-800"
                          : "border-slate-200 bg-white hover:bg-slate-50 text-slate-700"
                  }`}
              >
                <Wrench className="size-3.5" aria-hidden="true" />
                <span>
                {aiDegradedState.isDegraded
                    ? "Đang rà soát thủ công"
                    : "Thủ công"}
              </span>
              </button>
              <button
                  type="button"
                  disabled={exporting || exportLocked}
                  onClick={handleDownloadZip}
                  title="Tải gói bằng chứng kiểm toán .ZIP (JSON + CSV an toàn + PDF/DOCX)"
                  className="h-10 px-3 rounded-xl border border-sky-200 bg-sky-50 hover:bg-sky-100 text-sky-800 text-[12px] font-semibold inline-flex items-center gap-1.5 transition-colors disabled:opacity-50"
              >
                <FileArchive className="size-3.5" aria-hidden="true" />
                <span>Tải gói .ZIP</span>
              </button>
              <button
                  type="button"
                  disabled={sealingSnapshot || incompleteBatch || isStale}
                  onClick={handleSealSnapshot}
                  title="Niêm phong & chứng thực bản chụp hồ sơ (Snapshot SHA-256)"
                  className="h-10 px-3 rounded-xl border border-slate-200 bg-white hover:bg-slate-50 text-slate-700 text-[12px] font-semibold inline-flex items-center gap-1.5 transition-colors disabled:opacity-50"
              >
                <Stamp className="size-3.5" aria-hidden="true" />
                <span>{snapshotHash ? "Đã niêm phong ✓" : "Niêm phong"}</span>
              </button>
              <button
                  type="button"
                  disabled={exporting || exportLocked}
                  onClick={handleExportJson}
                  title="Xuất gói bằng chứng JSON (DAT 01–06)"
                  className="h-10 px-3 rounded-xl border border-slate-200 bg-white hover:bg-slate-50 text-slate-700 text-[12px] font-semibold inline-flex items-center gap-1.5 transition-colors disabled:opacity-50"
              >
                <Download className="size-3.5" aria-hidden="true" />
                <span>JSON</span>
              </button>
              <button
                  type="button"
                  disabled={exporting || exportLocked}
                  onClick={handlePrintEvidenceReport}
                  title="In / Lưu báo cáo bằng chứng PDF"
                  className="h-10 px-3 rounded-xl border border-slate-200 bg-white hover:bg-slate-50 text-slate-700 text-[12px] font-semibold inline-flex items-center gap-1.5 transition-colors disabled:opacity-50"
              >
                <Printer className="size-3.5" aria-hidden="true" />
                <span>In PDF</span>
              </button>
              <button
                  type="button"
                  onClick={() => setSupplementOpen(true)}
                  className={`h-10 px-4 rounded-xl text-[13px] font-semibold inline-flex items-center gap-2 transition-colors ${
                      isIncomplete
                          ? "bg-rose-600 hover:bg-rose-700 text-white shadow-sm ring-4 ring-rose-600/15"
                          : "border border-slate-300 bg-white hover:bg-slate-50 text-slate-700"
                  }`}
              >
                {isIncomplete && (
                    <AlertTriangle className="size-4" aria-hidden="true" />
                )}
                <span>
                {isIncomplete ? "Yêu cầu bổ sung ngay" : "Yêu cầu bổ sung"}
              </span>
              </button>
              <button
                  type="button"
                  disabled={isStale || incompleteBatch}
                  onClick={() => !isStale && setConfirmOpen(true)}
                  title={
                    isStale
                        ? "Nút xuất bàn giao cũ đã bị khóa do hồ sơ ở trạng thái STALE. Vui lòng xác nhận phần bị ảnh hưởng và mở lại rà soát trước."
                        : undefined
                  }
                  className={`h-10 px-4 rounded-xl text-[13px] font-semibold inline-flex items-center gap-2 transition-colors ${
                      isStale
                          ? "bg-purple-100 text-purple-700 border border-purple-300 cursor-not-allowed opacity-85"
                          : isIncomplete
                              ? "bg-slate-200 hover:bg-slate-300/80 text-slate-600"
                              : "bg-sky-700 hover:bg-sky-800 text-white shadow-sm"
                  }`}
              >
                {(isIncomplete || isStale) && (
                    <Lock className="size-3.5" aria-hidden="true" />
                )}
                <span>
                {isStale
                    ? "Đã khóa bàn giao cũ (STALE)"
                    : isIncomplete
                        ? "Xác nhận bàn giao (Chưa đủ điều kiện)"
                        : "Xác nhận & Chuyển xử lý"}
              </span>
                {!isIncomplete && !isStale && (
                    <ArrowRight className="size-4" aria-hidden="true" />
                )}
              </button>
            </div>
          </div>

          {!isStale && staleHandoff && (
              <div className="rounded-[10px] border border-amber-300 bg-amber-50 px-4 py-3 flex items-center gap-2.5 text-[12px] text-amber-900">
                <AlertTriangle className="size-4 text-amber-600 shrink-0" />
                <span>
              <strong>STALE — Cần rà soát lại:</strong> Xác nhận sẵn sàng ở phiên bản trước đã hết hiệu lực do hồ sơ vừa cập nhật phiên bản mới (v{dossier.version}). Bản ghi xác nhận lịch sử vẫn được giữ nguyên để kiểm toán.
            </span>
              </div>
          )}

          {quarantineInfo.hasQuarantined && (
              <div
                  role="alert"
                  className="rounded-xl border-2 border-rose-300 bg-rose-50 px-4 py-3.5 flex flex-col gap-2 text-[12px] text-rose-950"
              >
                <div className="flex flex-wrap items-center gap-2">
                  <AlertTriangle
                      className="size-4 text-rose-600 shrink-0"
                      aria-hidden="true"
                  />
                  <strong className="text-[13px] font-semibold text-rose-950">
                    Đã tạm dừng OCR vì lô có tệp bị cách ly — vui lòng nộp lại đủ bộ tệp sạch
                  </strong>
                  <span className="px-1.5 py-0.5 rounded bg-rose-100 border border-rose-200 font-mono text-[10px] font-semibold text-rose-800">
                QUARANTINED ({quarantineInfo.count})
              </span>
                </div>
                <div className="flex flex-wrap items-center gap-2 text-[11px] text-rose-800">
                  {dossier.inventory && (
                      <span>
                  Tiếp nhận hợp lệ:{" "}
                        <strong>
                    {dossier.inventory.receivedCount}/
                          {dossier.inventory.declaredCount}
                  </strong>{" "}
                        tệp.
                </span>
                  )}
                  {quarantineInfo.items.map((item, idx) => (
                      <span
                          key={item.clientFileId || item.fileId || idx}
                          className="px-2 py-0.5 rounded bg-white border border-rose-200 font-mono text-[10px] text-rose-700"
                      >
                  {item.reasonCode || "QUARANTINED"}
                </span>
                  ))}
                </div>
              </div>
          )}

          <VersionConflictBanner
              conflict={versionConflict}
              reloading={reloadingLatest}
              onReload={handleReloadLatestVersion}
              onDismiss={() => setVersionConflict(null)}
          />

          <AiDegradedModeBanner
              degradedState={aiDegradedState}
              manualEffortMinutes={manualEffortMinutes}
              onChangeEffortMinutes={setManualEffortMinutes}
              retrying={reloadingLatest}
              onRetryAi={handleReloadLatestVersion}
              onExitManualMode={() => setManualFallbackEnabled(false)}
          />

          {isStale && (
              <div className="rounded-[12px] border border-[#D8B4FE] bg-[#FAF5FF] px-5 py-4 flex flex-col gap-3">
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div className="flex items-start gap-2.5">
                    <AlertTriangle className="size-5 text-[#7E22CE] shrink-0 mt-0.5" />
                    <div className="flex flex-col gap-1">
                      <div className="flex flex-wrap items-center gap-2">
                    <span className="text-[14px] font-bold text-[#581C87]">
                      Trạng thái sẵn sàng bàn giao đã mất hiệu lực (STALE)
                    </span>
                        {dossier.staleReasonCode && (
                            <span className="px-2 py-0.5 rounded bg-[#F3E8FF] border border-[#D8B4FE] text-[11px] font-mono font-semibold text-[#6B21A8]">
                        {dossier.staleReasonCode}
                      </span>
                        )}
                      </div>
                      <p className="text-[12px] text-[#6B21A8] leading-relaxed">
                        <strong>Nguyên nhân:</strong>{" "}
                        {staleMeta?.label ||
                            dossier.staleReasonCode ||
                            "Thay đổi dữ liệu hồ sơ"}
                        {dossier.staleReasonDetail
                            ? ` — ${dossier.staleReasonDetail}`
                            : ""}
                      </p>
                      <div className="flex flex-wrap items-center gap-3 text-[11px] text-[#7E22CE]">
                    <span>
                      <strong>Thời điểm gây STALE:</strong>{" "}
                      {formatDateTimeVi(dossier.staleAt)}
                    </span>
                        {dossier.affectedDocumentTypes?.length > 0 && (
                            <span>
                        <strong>Phần bị ảnh hưởng:</strong>{" "}
                              {dossier.affectedDocumentTypes
                                  .map(
                                      (code) => DOC_TYPE_META[code]?.shortTitle || code
                                  )
                                  .join(", ")}
                      </span>
                        )}
                      </div>
                    </div>
                  </div>
                </div>

                <div className="flex flex-wrap items-center justify-between gap-3 pt-2 border-t border-[#E9D5FF]">
                  <label className="inline-flex items-center gap-2 text-[12px] font-medium text-[#581C87] cursor-pointer">
                    <input
                        type="checkbox"
                        disabled={incompleteBatch}
                        checked={!incompleteBatch && staleAffectedChecked}
                        onChange={(e) => setStaleAffectedChecked(e.target.checked)}
                        className="rounded border-purple-400 text-purple-700 focus:ring-purple-500"
                    />
                    <span>
                  Tôi đã kiểm tra lại phần chứng từ/thông tin bị ảnh hưởng nêu trên
                  (lịch sử quyết định cũ vẫn được giữ nguyên ở chế độ chỉ đọc).
                </span>
                  </label>

                  <button
                      type="button"
                      disabled={
                          incompleteBatch || !staleAffectedChecked || reopeningReview
                      }
                      onClick={handleReopenFromStale}
                      className="px-4 py-2 rounded-lg bg-[#7E22CE] hover:bg-[#6B21A8] text-white text-[12px] font-semibold transition-colors disabled:opacity-50 disabled:cursor-not-allowed"
                  >
                    {reopeningReview
                        ? "Đang mở lại rà soát..."
                        : "Xác nhận phần thay đổi & Mở lại rà soát"}
                  </button>
                </div>
              </div>
          )}

          {(actionSuccessMsg || isAlreadyReady) && (
              <div className="rounded-[10px] border border-[#BBF7D0] bg-[#F0FDF4] px-4 py-3 flex items-center gap-2.5 text-[12px] text-[#15803D]">
                <CheckCircle2 className="size-4 shrink-0" />
                <span>
              {actionSuccessMsg ||
                  "Hồ sơ này đang ở trạng thái READY_FOR_CREDIT_REVIEW (Sẵn sàng thẩm định tín dụng)."}
            </span>
              </div>
          )}

          <div className="grid grid-cols-1 lg:grid-cols-[400px_minmax(0,1fr)] xl:grid-cols-[440px_minmax(0,1fr)] gap-5 items-stretch min-w-0">
            <section className="min-w-0 bg-white border border-[#E2E8F0] rounded-[12px] flex flex-col justify-between overflow-clip">
              <div>
                <div className="grid grid-cols-3 border-b border-slate-200 bg-slate-50/80 p-1.5 gap-1">
                  <button
                      type="button"
                      onClick={() => setActiveLeftTab("checklist")}
                      className={`py-2 px-2 rounded-lg text-[11px] font-semibold transition-colors ${
                          activeLeftTab === "checklist"
                              ? "bg-white text-slate-900 shadow-xs border border-slate-200"
                              : "text-slate-600 hover:text-slate-900"
                      }`}
                  >
                    Checklist ({validCount}/{REQUIRED_DOC_ORDER.length})
                  </button>
                  <button
                      type="button"
                      onClick={() => setActiveLeftTab("three-layer")}
                      className={`py-2 px-2 rounded-lg text-[11px] font-semibold inline-flex items-center justify-center gap-1 transition-colors ${
                          activeLeftTab === "three-layer"
                              ? "bg-white text-sky-800 shadow-xs border border-sky-200"
                              : "text-slate-600 hover:text-slate-900"
                      }`}
                  >
                    <Layers className="size-3" />
                    <span>3 lớp ({displayThreeLayerFields.length})</span>
                  </button>
                  <button
                      type="button"
                      onClick={() => setActiveLeftTab("governance")}
                      className={`py-2 px-2 rounded-lg text-[11px] font-semibold transition-colors ${
                          activeLeftTab === "governance"
                              ? "bg-white text-slate-900 shadow-xs border border-slate-200"
                              : "text-slate-600 hover:text-slate-900"
                      }`}
                  >
                    Ngoại lệ ({govExceptions.length})
                  </button>
                </div>

                <div hidden={activeLeftTab !== "three-layer"}>
                  <ThreeLayerVerificationTable
                      key={JSON.stringify([applicationId, dossier.version])}
                      fields={displayThreeLayerFields}
                      loading={loadingFields}
                      saving={savingFields}
                      readOnly={isAlreadyReady || isStale}
                      onRefresh={loadExtractedFields}
                      onSaveDecisions={handleSaveThreeLayer}
                      onJumpToField={handleJumpToField}
                  />
                </div>

                {activeLeftTab === "governance" && (
                    <GovernanceExceptionPanel
                        exceptions={govExceptions}
                        currentUserId={user?.identifier || ""}
                        saving={savingGovEx}
                        onCreate={handleCreateGovException}
                        onDecide={handleDecideGovException}
                    />
                )}

                {activeLeftTab === "checklist" && (
                    <>
                      <div className="px-[22px] pt-[18px] pb-4 border-b border-slate-200 flex flex-col gap-2.5">
                        <div className="flex items-center justify-between gap-2">
                          <h2 className="text-[15px] font-semibold text-slate-900">
                            Checklist rà soát ({REQUIRED_DOC_ORDER.length} nhóm chứng từ)
                          </h2>
                          <span
                              className={`text-[12px] font-bold tabular-nums ${
                                  validCount === REQUIRED_DOC_ORDER.length
                                      ? "text-emerald-700"
                                      : "text-rose-600"
                              }`}
                          >
                        {validCount}/{REQUIRED_DOC_ORDER.length} Hợp lệ
                      </span>
                        </div>

                        <div className="h-2 w-full rounded-full bg-slate-100 overflow-hidden">
                          <div
                              className={`h-full rounded-full transition-all duration-300 ${
                                  validCount === REQUIRED_DOC_ORDER.length
                                      ? "bg-emerald-500"
                                      : "bg-amber-500"
                              }`}
                              style={{
                                width: `${Math.round(
                                    (validCount / REQUIRED_DOC_ORDER.length) * 100
                                )}%`,
                              }}
                          />
                        </div>

                        <div className="flex flex-wrap items-center gap-1.5 text-[12px]">
                      <span className="font-semibold text-[#15803D]">
                        {validCount} hợp lệ
                      </span>
                          <span className="text-[#94A3B8]">·</span>
                          <span
                              className={`font-semibold ${
                                  issueCount > 0 ? "text-[#DC2626]" : "text-[#15803D]"
                              }`}
                          >
                        {issueCount} {issueCount > 0 ? "cần xử lý" : "lỗi"}
                      </span>
                          <span className="text-[#94A3B8]">·</span>
                          <span className="font-semibold text-[#B45309]">
                        {pendingCount} chờ kiểm tra
                      </span>
                          <span className="text-[#64748B] text-[11px]">
                        — {dossier.documents?.length || 0} file đã tải lên
                      </span>
                        </div>

                        <IntakeNotice dossier={dossier} />
                        <div className="flex items-center gap-1.5 text-[11px] text-[#64748B]">
                          <span className="size-1.5 rounded-full bg-[#0284C7] shrink-0" />
                          <Clock className="size-3 shrink-0" />
                          <span>
                        Thời gian kiểm tra:{" "}
                            {formatDateTimeVi(
                                dossier.evaluatedAt || dossier.versionCreatedAt
                            )}{" "}
                            · Phiên bản v{dossier.version}
                      </span>
                        </div>
                      </div>

                      <div className="p-[18px] pb-3 flex flex-col gap-3">
                        {checklistItems.map((item) => {
                          const isAccepted =
                              item.document?.reviewerDecision === "ACCEPTED";
                          const isValid = item.status === "VALID" || isAccepted;
                          const isError =
                              !isAccepted &&
                              (item.status === "PERIOD_GAP" ||
                                  item.status === "MISSING_BACK_SIDE" ||
                                  item.status === "MISSING_DOCUMENT");
                          const isSelected =
                              item.document &&
                              item.document.fileId === activeDoc?.fileId;

                          const cardBorder = isValid
                              ? "border-[#BBF7D0] bg-white"
                              : isError
                                  ? "border-[#FECACA] bg-[#FEF2F2]/40"
                                  : "border-[#FDE68A] bg-[#FFFBEB]/40";

                          const aiDocType = item.document
                              ? normalizeDocType(item.document.docType)
                              : "";

                          const saveDisabledReason = !editDecision
                              ? "Vui lòng chọn quyết định rà soát"
                              : editDecision === "ACCEPTED" && !editDocType
                                  ? "Vui lòng chọn loại chứng từ"
                                  : editDecision === "ACCEPTED" &&
                                  item.document?.pages?.length > 0 &&
                                  !editPage
                                      ? "Vui lòng chọn 1 trang đối chiếu trước khi lưu"
                                      : undefined;

                          return (
                              <div
                                  key={item.key}
                                  data-review-file={item.document?.fileId}
                                  onClick={() => handleJumpToPage(item)}
                                  className={`rounded-[10px] border p-4 flex flex-col gap-2.5 transition-all ${cardBorder} ${
                                      item.document
                                          ? "cursor-pointer hover:shadow-xs"
                                          : ""
                                  } ${isSelected ? "ring-2 ring-[#0284C7]/35" : ""}`}
                              >
                                <div className="flex items-center gap-2.5">
                                  {isValid ? (
                                      <CircleCheck className="size-[18px] text-[#15803D] shrink-0" />
                                  ) : (
                                      <CircleAlert
                                          className={`size-[18px] shrink-0 ${
                                              isError ? "text-[#DC2626]" : "text-[#B45309]"
                                          }`}
                                      />
                                  )}
                                  <span className="text-[14px] font-semibold text-[#0F172A]">
                              {item.title}
                            </span>
                                </div>

                                <div>
                                  <DocStatusBadge status={item.status} />
                                </div>

                                <p
                                    className={`text-[12px] leading-[1.45] ${
                                        isValid
                                            ? "text-[#475569]"
                                            : isError
                                                ? "text-[#DC2626]"
                                                : "text-[#B45309]"
                                    }`}
                                >
                                  {item.reason}
                                </p>

                                <div className="flex flex-wrap items-center justify-between gap-2 pt-2 border-t border-slate-100 text-[10px]">
                                  <div className="flex items-center gap-1.5 font-mono">
                                    {item.document ? (
                                        <>
                                          {typeof item.document.confidence ===
                                              "number" && (
                                                  <span className="px-1.5 py-0.5 rounded bg-slate-100 text-slate-700 font-semibold tabular-nums">
                                      OCR{" "}
                                                    {Math.round(
                                                        item.document.confidence <= 1
                                                            ? item.document.confidence * 100
                                                            : item.document.confidence
                                                    )}
                                                    %
                                    </span>
                                              )}
                                          {item.document.fileHashSha256 ? (
                                              <span className="px-1.5 py-0.5 rounded bg-emerald-50 text-emerald-700 font-semibold">
                                      SHA-256 ✓
                                    </span>
                                          ) : (
                                              <span className="px-1.5 py-0.5 rounded bg-slate-100 text-slate-600 font-semibold">
                                      Đã tải lên
                                    </span>
                                          )}
                                          {item.document.pageCount > 0 && (
                                              <span className="text-slate-400 tabular-nums">
                                      {item.document.pageCount} trang
                                    </span>
                                          )}
                                        </>
                                    ) : (
                                        <span className="px-1.5 py-0.5 rounded bg-rose-50 text-rose-700 font-semibold">
                                  Chưa có tệp
                                </span>
                                    )}
                                  </div>

                                  {item.document && (
                                      <button
                                          type="button"
                                          onClick={(e) => {
                                            e.stopPropagation();
                                            handleJumpToPage(item);
                                          }}
                                          className="inline-flex items-center gap-1 text-[11px] font-bold text-sky-600 hover:underline"
                                      >
                                        <Eye className="size-3.5" aria-hidden="true" />
                                        <span>
                                  {!isValid &&
                                  item.status !== "PENDING" &&
                                  item.pageAnchor !== null
                                      ? `Xem lỗi tại Trang ${item.pageAnchor} →`
                                      : "Xem PDF →"}
                                </span>
                                      </button>
                                  )}
                                </div>

                                {item.document &&
                                    !isValid &&
                                    item.status !== "PENDING" &&
                                    item.pageAnchor === null && (
                                        <p className="text-[11px] text-amber-700">
                                          Không xác định được trang lỗi.
                                        </p>
                                    )}

                                {item.document?.pages?.some((p) => p.needsReview) && (
                                    <div
                                        className="flex flex-wrap gap-1.5"
                                        aria-label="Trang cần kiểm tra"
                                    >
                                      {item.document.pages
                                          .filter((p) => p.needsReview)
                                          .map((p) => (
                                              <button
                                                  key={p.number}
                                                  type="button"
                                                  className="rounded border border-amber-300 bg-amber-50 px-2 py-1 text-xs text-amber-950"
                                                  onClick={(event) => {
                                                    event.stopPropagation();
                                                    handleSelectTabDocument(
                                                        item.document,
                                                        p.number
                                                    );
                                                  }}
                                              >
                                                Trang {p.number} ·{" "}
                                                {({
                                                  UNKNOWN_PAGE: "Chưa phân loại",
                                                  BLURRY: "Ảnh mờ",
                                                  NO_RESULT: "Thiếu kết quả",
                                                  PENDING: "Chờ OCR",
                                                })[p.finding] || "Cần rà soát"}
                                              </button>
                                          ))}
                                    </div>
                                )}

                                {item.document?.reviewerPageAnchor && (
                                    <p className="text-xs text-slate-700">
                                      Cán bộ đã đối chiếu trang{" "}
                                      {item.document.reviewerPageAnchor}
                                    </p>
                                )}

                                {item.document && (
                                    <div
                                        className="pt-2 border-t border-slate-100 flex flex-col gap-2"
                                        onClick={(e) => e.stopPropagation()}
                                    >
                                      <div className="flex flex-wrap items-center justify-between gap-1.5">
                                        <div className="flex flex-wrap items-center gap-1.5 text-[10px]">
                                          {item.document.reviewerDecision ===
                                          "ACCEPTED" ? (
                                              <span className="inline-flex items-center gap-1 px-1.5 py-0.5 rounded bg-emerald-100 text-emerald-800 font-semibold">
                                      <ShieldCheck className="size-3" />
                                      Cán bộ đã duyệt
                                    </span>
                                          ) : item.document.reviewerDecision ===
                                          "REJECTED" ? (
                                              <span className="inline-flex items-center gap-1 px-1.5 py-0.5 rounded bg-rose-100 text-rose-800 font-semibold">
                                      <XCircle className="size-3" />
                                      Cán bộ từ chối
                                    </span>
                                          ) : (
                                              <span className="px-1.5 py-0.5 rounded bg-slate-100 text-slate-600 font-medium">
                                      {aiDocType === "UNKNOWN"
                                          ? "Gợi ý theo tên tệp"
                                          : "AI đề xuất"}
                                    </span>
                                          )}
                                          {item.document.reviewerOverrideDocType && (
                                              <span className="px-1.5 py-0.5 rounded bg-sky-50 text-sky-700 font-medium">
                                      Đã đổi loại
                                    </span>
                                          )}
                                        </div>

                                        {!isAlreadyReady && (
                                            <div className="flex items-center gap-1.5">
                                              {item.document.reviewerDecision ===
                                              "ACCEPTED" ? (
                                                  <button
                                                      type="button"
                                                      disabled={
                                                          savingReview || incompleteBatch
                                                      }
                                                      onClick={() => handleUndoConfirm(item)}
                                                      title="Hủy trạng thái đã duyệt để quay về AI đề xuất"
                                                      className="px-2 py-0.5 rounded-md border border-amber-200 bg-amber-50 hover:bg-amber-100 text-amber-800 text-[11px] font-semibold transition-colors disabled:opacity-50"
                                                  >
                                                    Hủy xác nhận
                                                  </button>
                                              ) : (
                                                  <button
                                                      type="button"
                                                      disabled={
                                                          savingReview || incompleteBatch
                                                      }
                                                      onClick={() => handleQuickAccept(item)}
                                                      title="Xác nhận đạt ngay (áp dụng cho cả tệp)"
                                                      className="px-2 py-0.5 rounded-md border border-emerald-200 bg-emerald-50 hover:bg-emerald-100 text-emerald-700 text-[11px] font-semibold transition-colors disabled:opacity-50"
                                                  >
                                                    Xác nhận
                                                  </button>
                                              )}
                                              <button
                                                  type="button"
                                                  onClick={() =>
                                                      editingFileId === item.document.fileId
                                                          ? setEditingFileId(null)
                                                          : openInlineReview(item.document)
                                                  }
                                                  className="inline-flex items-center gap-1 px-2 py-0.5 rounded-md bg-slate-100 hover:bg-slate-200 text-slate-700 text-[11px] font-medium transition-colors"
                                              >
                                                <Pencil className="size-2.5" />
                                                <span>Sửa</span>
                                              </button>
                                            </div>
                                        )}
                                      </div>

                                      {item.document.reviewerNote && (
                                          <p className="text-[11px] text-slate-600 bg-slate-50 rounded-md px-2 py-1">
                                            <strong>
                                              Ghi chú (
                                              {item.document.reviewedBy || "cán bộ"}):
                                            </strong>{" "}
                                            {item.document.reviewerNote}
                                          </p>
                                      )}

                                      {editingFileId === item.document.fileId && (
                                          <div className="rounded-lg border border-sky-200 bg-sky-50/50 p-2.5 flex flex-col gap-2">
                                            <div className="grid grid-cols-2 gap-2">
                                              <label className="flex flex-col gap-1">
                                      <span className="text-[10px] font-semibold text-slate-600">
                                        Loại chứng từ (chỉ đổi nếu AI sai)
                                      </span>
                                                <select
                                                    value={editDocType}
                                                    aria-label="Loại chứng từ"
                                                    onWheel={(e) => e.currentTarget.blur()}
                                                    onChange={(e) =>
                                                        setEditDocType(e.target.value)
                                                    }
                                                    className="h-8 px-2 rounded-md border border-slate-200 bg-white text-[11px] text-slate-800"
                                                >
                                                  <option value="">Chưa phân loại</option>
                                                  <option value="NATIONAL_ID">
                                                    1. CCCD / CMND
                                                  </option>
                                                  <option value="LABOR_CONTRACT">
                                                    2. Hợp đồng lao động
                                                  </option>
                                                  <option value="BANK_STATEMENT">
                                                    3. Sao kê lương
                                                  </option>
                                                  <option value="LOAN_APPLICATION">
                                                    4. Đơn đăng ký vay
                                                  </option>
                                                </select>
                                              </label>
                                              <label className="flex flex-col gap-1">
                                      <span className="text-[10px] font-semibold text-slate-600">
                                        Quyết định rà soát
                                      </span>
                                                <select
                                                    value={editDecision}
                                                    aria-label="Quyết định rà soát"
                                                    onWheel={(e) => e.currentTarget.blur()}
                                                    onChange={(e) =>
                                                        setEditDecision(e.target.value)
                                                    }
                                                    className="h-8 px-2 rounded-md border border-slate-200 bg-white text-[11px] text-slate-800"
                                                >
                                                  <option value="">Chọn quyết định</option>
                                                  <option value="ACCEPTED">
                                                    Chấp nhận (Đạt)
                                                  </option>
                                                  <option value="REJECTED">
                                                    Từ chối (Cần bổ sung)
                                                  </option>
                                                </select>
                                              </label>
                                            </div>
                                            {editDocType &&
                                                aiDocType !== "UNKNOWN" &&
                                                editDocType !== aiDocType && (
                                                    <p className="text-[10px] font-medium text-amber-800 bg-amber-50 border border-amber-200 rounded-md px-2 py-1">
                                                      Lưu ý: đang đổi phân loại từ{" "}
                                                      <strong>
                                                        {DOC_TYPE_META[aiDocType]
                                                            ?.shortTitle || aiDocType}
                                                      </strong>{" "}
                                                      sang{" "}
                                                      <strong>
                                                        {DOC_TYPE_META[editDocType]
                                                            ?.shortTitle || editDocType}
                                                      </strong>
                                                      .
                                                    </p>
                                                )}
                                            <label className="flex flex-col gap-1">
                                    <span className="text-[10px] font-semibold text-slate-600">
                                      Trang chứa bằng chứng đối chiếu (duyệt cả tệp{" "}
                                      {item.document.pages?.length || 1} trang)
                                    </span>
                                              <select
                                                  aria-label="Trang đối chiếu"
                                                  value={editPage}
                                                  onWheel={(e) => e.currentTarget.blur()}
                                                  className="h-8 rounded-md border border-slate-200 bg-white px-2 text-xs"
                                                  onChange={(event) => {
                                                    setEditPage(event.target.value);
                                                    if (event.target.value)
                                                      handleSelectTabDocument(
                                                          item.document,
                                                          Number(event.target.value)
                                                      );
                                                  }}
                                              >
                                                <option value="">
                                                  -- Chọn trang đã mở kiểm tra --
                                                </option>
                                                {(item.document.pages || []).map((p) => (
                                                    <option key={p.number} value={p.number}>
                                                      Trang {p.number}
                                                    </option>
                                                ))}
                                              </select>
                                            </label>
                                            <label className="flex flex-col gap-1">
                                    <span className="text-[10px] font-semibold text-slate-600">
                                      Ghi chú rà soát
                                    </span>
                                              <input
                                                  type="text"
                                                  value={editNote}
                                                  onChange={(e) =>
                                                      setEditNote(e.target.value)
                                                  }
                                                  placeholder="Nhập lý do xác nhận / sửa phân loại..."
                                                  className="h-8 px-2.5 rounded-md border border-slate-200 bg-white text-[11px] text-slate-800"
                                              />
                                            </label>
                                            <div className="flex justify-end gap-1.5">
                                              <button
                                                  type="button"
                                                  onClick={() => setEditingFileId(null)}
                                                  className="px-2.5 py-1 rounded-md text-[11px] text-slate-600 hover:bg-slate-200/70"
                                              >
                                                Hủy
                                              </button>
                                              <button
                                                  type="button"
                                                  disabled={
                                                      savingReview ||
                                                      incompleteBatch ||
                                                      Boolean(saveDisabledReason)
                                                  }
                                                  title={saveDisabledReason}
                                                  onClick={() =>
                                                      handleSaveInlineReview(item.document)
                                                  }
                                                  className="px-3 py-1 rounded-md bg-sky-700 hover:bg-sky-800 text-white text-[11px] font-semibold disabled:opacity-50"
                                              >
                                                {savingReview
                                                    ? "Đang lưu..."
                                                    : "Lưu rà soát"}
                                              </button>
                                            </div>
                                          </div>
                                      )}
                                    </div>
                                )}
                              </div>
                          );
                        })}
                      </div>
                    </>
                )}
              </div>

              <div className="bg-white border border-slate-200 rounded-xl shadow-[0_1px_2px_rgba(15,23,42,0.03)] p-4 flex flex-col gap-3">
                <div className="flex items-center justify-between gap-2">
                  <div>
                    <h3 className="text-[13px] font-semibold text-slate-900">
                      Ngoại lệ theo chứng từ (Maker-Checker)
                    </h3>
                    <p className="text-[11px] text-slate-500">
                      Không áp dụng cho CCCD bắt buộc · Người đề xuất không tự duyệt
                    </p>
                  </div>
                  <button
                      type="button"
                      onClick={() => setShowExForm((v) => !v)}
                      className="px-2.5 py-1 rounded-lg border border-slate-200 bg-slate-50 hover:bg-slate-100 text-[11px] font-semibold text-slate-700"
                  >
                    {showExForm ? "Đóng" : "+ Đề xuất"}
                  </button>
                </div>

                {showExForm && (
                    <form
                        onSubmit={handleCreateException}
                        className="rounded-lg border border-slate-200 bg-slate-50/70 p-3 flex flex-col gap-2"
                    >
                      <div className="grid grid-cols-2 gap-2">
                        <select
                            value={exDocType}
                            onChange={(e) => setExDocType(e.target.value)}
                            className="h-8 px-2 rounded-md border border-slate-200 bg-white text-[11px]"
                        >
                          <option value="LABOR_CONTRACT">Hợp đồng lao động</option>
                          <option value="BANK_STATEMENT">Sao kê lương</option>
                          <option value="LOAN_APPLICATION">Đơn đăng ký vay</option>
                          <option value="NATIONAL_ID">
                            CCCD (sẽ bị chặn theo luật)
                          </option>
                        </select>
                        <input
                            type="number"
                            min={1}
                            max={90}
                            value={exDays}
                            onChange={(e) => setExDays(e.target.value)}
                            placeholder="Hạn (ngày)"
                            className="h-8 px-2 rounded-md border border-slate-200 bg-white text-[11px]"
                        />
                      </div>
                      <input
                          type="text"
                          required
                          value={exBasis}
                          onChange={(e) => setExBasis(e.target.value)}
                          placeholder="Cơ sở & lý do đề xuất ngoại lệ..."
                          className="h-8 px-2.5 rounded-md border border-slate-200 bg-white text-[11px]"
                      />
                      <div className="flex justify-end">
                        <button
                            type="submit"
                            disabled={savingEx}
                            className="px-3 py-1 rounded-md bg-sky-700 hover:bg-sky-800 text-white text-[11px] font-semibold disabled:opacity-50"
                        >
                          {savingEx ? "Đang gửi..." : "Gửi đề xuất ngoại lệ"}
                        </button>
                      </div>
                    </form>
                )}

                {exceptions.length === 0 ? (
                    <p className="text-[11px] text-slate-500">
                      {govExceptions.length > 0
                          ? `Xem ${govExceptions.length} ngoại lệ trong tab Ngoại lệ ở trên.`
                          : "Chưa có đề xuất trong danh sách theo chứng từ."}
                    </p>
                ) : (
                    <div className="flex flex-col gap-2">
                      {exceptions.map((ex) => {
                        const isSelf =
                            user?.identifier?.toLowerCase() ===
                            ex.requestedBy?.toLowerCase();
                        return (
                            <div
                                key={ex.exceptionId}
                                className="rounded-lg border border-slate-200 p-2.5 flex flex-col gap-1.5 text-[11px]"
                            >
                              <div className="flex items-center justify-between gap-2">
                          <span className="font-semibold text-slate-800">
                            {DOC_TYPE_META[ex.docType]?.shortTitle ||
                                ex.docType}
                          </span>
                                <span
                                    className={`px-1.5 py-0.5 rounded font-semibold text-[10px] ${
                                        ex.status === "APPROVED"
                                            ? "bg-emerald-50 text-emerald-700"
                                            : ex.status === "REJECTED" ||
                                            ex.status === "EXPIRED"
                                                ? "bg-rose-50 text-rose-700"
                                                : "bg-amber-50 text-amber-700"
                                    }`}
                                >
                            {ex.status}
                          </span>
                              </div>
                              <p className="text-slate-600">{ex.basis}</p>
                              <div className="text-[10px] text-slate-400">
                                Đề xuất: <strong>{ex.requestedBy}</strong>
                                {ex.approvedBy ? (
                                    <>
                                      {" "}
                                      · Duyệt: <strong>{ex.approvedBy}</strong>
                                    </>
                                ) : null}
                                {" · "}Hạn: {formatDateTimeVi(ex.expiresAt)}
                              </div>
                              {ex.status === "PENDING" && (
                                  <div className="flex items-center gap-1.5 pt-1">
                                    <button
                                        type="button"
                                        disabled={savingEx}
                                        onClick={() =>
                                            handleDecideException(
                                                ex.exceptionId,
                                                "APPROVED"
                                            )
                                        }
                                        title={
                                          isSelf
                                              ? "Maker-Checker: Người đề xuất không thể tự duyệt"
                                              : "Phê duyệt ngoại lệ"
                                        }
                                        className="px-2 py-0.5 rounded bg-emerald-600 hover:bg-emerald-700 text-white text-[10px] font-semibold disabled:opacity-50"
                                    >
                                      Phê duyệt
                                    </button>
                                    <button
                                        type="button"
                                        disabled={savingEx}
                                        onClick={() =>
                                            handleDecideException(
                                                ex.exceptionId,
                                                "REJECTED"
                                            )
                                        }
                                        className="px-2 py-0.5 rounded bg-rose-50 hover:bg-rose-100 text-rose-700 text-[10px] font-semibold disabled:opacity-50"
                                    >
                                      Từ chối
                                    </button>
                                  </div>
                              )}
                            </div>
                        );
                      })}
                    </div>
                )}
              </div>

              <div className="px-[18px] pt-1 pb-4">
                <div className="bg-[#FFFBEB] border border-[#FDE68A] rounded-[8px] px-3 py-2.5">
                  <p className="text-[11px] font-medium text-[#92400E] leading-[1.45]">
                    {DISCLAIMER_TEXT}
                  </p>
                </div>
              </div>
            </section>

            <section className="min-w-0 min-h-[700px]">
              <Suspense
                  fallback={
                    <p role="status" className="p-4">
                      Đang tải trình xem tài liệu…
                    </p>
                  }
              >
                <DocumentPreviewCanvas
                    key={JSON.stringify([
                      dossier.applicationId,
                      dossier.version,
                      activeDoc?.fileId,
                      activeDoc?.fileHashSha256,
                    ])}
                    applicationId={dossier.applicationId}
                    applicantName={dossier.applicantName}
                    document={activeDoc}
                    documents={dossier.documents || []}
                    onSelectDocument={handleSelectTabDocument}
                    currentPage={currentPage}
                    onPageChange={setCurrentPage}
                    useMockApi={false}
                    highlightPulse={highlightPulse}
                    onPageCountKnown={(count) => {
                      if (!activeDoc) return;

                      const key = JSON.stringify([
                        dossier.applicationId,
                        dossier.version,
                        activeDoc.fileId,
                        activeDoc.fileHashSha256,
                      ]);
                      setActualPageCounts((prev) =>
                          prev[key] === count ? prev : { ...prev, [key]: count }
                      );
                    }}
                />
              </Suspense>
            </section>
          </div>

          {dossier.decisionHistory?.length > 0 && (
              <section
                  aria-labelledby="decision-history-heading"
                  className="bg-white border border-slate-200 rounded-2xl p-4 sm:p-6 shadow-card"
              >
                <div className="flex flex-wrap items-center justify-between gap-2 mb-3">
                  <h2
                      id="decision-history-heading"
                      className="flex items-center gap-2 text-sm font-bold text-slate-900"
                  >
                    <Lock className="size-4 text-purple-600" aria-hidden="true" />
                    Lịch sử quyết định
                  </h2>
                  <span className="rounded bg-slate-100 px-2 py-1 text-xs text-slate-700">
                Chỉ đọc · {dossier.decisionHistory.length} bản ghi
              </span>
                </div>
                {staleHandoff && (
                    <p className="mb-3 rounded-lg bg-amber-50 px-3 py-2 text-sm text-amber-950">
                      Quyết định cũ đã mất hiệu lực. Không dùng lịch sử này để bàn giao hồ sơ hiện tại.
                    </p>
                )}
                <div className="flex flex-col gap-3">
                  {dossier.decisionHistory.map((item) => (
                      <div
                          key={item.decisionId}
                          className="rounded-xl border border-slate-200 bg-slate-50/70 px-4 py-3 flex flex-wrap items-start justify-between gap-2"
                      >
                        <div className="flex flex-col gap-1">
                          <div className="flex flex-wrap items-center gap-2">
                            {item.decisionStatus === "READY_FOR_CREDIT_REVIEW" &&
                            staleHandoff ? (
                                <span className="rounded-full bg-slate-200 px-2 py-1 text-xs font-medium text-slate-800">
                          Đã từng sẵn sàng bàn giao
                        </span>
                            ) : (
                                <CompletenessStatusBadge
                                    status={item.decisionStatus}
                                    role="OFFICER"
                                />
                            )}
                            <span className="text-[12px] font-semibold text-slate-800">
                        Phiên bản v{item.dossierVersion} ·{" "}
                              {item.reviewerName || item.decidedBy}
                      </span>
                            {item.staleReasonCode && (
                                <span className="px-1.5 py-0.5 rounded bg-purple-100 text-[10px] font-mono text-purple-800">
                          {item.staleReasonCode}
                        </span>
                            )}
                          </div>
                          {item.note && (
                              <p className="text-[12px] text-slate-600 break-words">
                                {item.note}
                              </p>
                          )}
                          {item.affectedDocumentTypes?.length > 0 && (
                              <p className="text-[11px] text-slate-500">
                                Chứng từ bị ảnh hưởng:{" "}
                                {item.affectedDocumentTypes.join(", ")}
                              </p>
                          )}
                        </div>
                        <div className="text-right text-[11px] font-mono text-slate-500">
                          <time dateTime={item.decidedAt}>
                            {item.decisionType === "SNAPSHOT_VERIFIED"
                                ? "Bản ghi lúc "
                                : ""}
                            {formatDateTimeVi(item.decidedAt)}
                          </time>
                          <div className="text-[10px] text-slate-400">
                            Chỉ đọc · Không thể xóa/sửa
                          </div>
                        </div>
                      </div>
                  ))}
                </div>
              </section>
          )}

          {dossier.auditLogs?.length > 0 && (
              <section className="bg-white border border-slate-200 rounded-2xl p-6 shadow-card">
                <div className="flex items-center justify-between mb-5">
                  <div className="flex items-center gap-2 text-[14px] font-bold text-slate-900">
                    <History className="size-4 text-sky-600" aria-hidden="true" />
                    <span>
                  Lịch sử Phiên bản &amp; Nhật ký kiểm toán (Audit Trail)
                </span>
                  </div>
                  <span className="text-[11px] font-mono text-slate-400 tabular-nums">
                {dossier.auditLogs.length} sự kiện
              </span>
                </div>
                <div className="relative pl-5 border-l-2 border-slate-200 flex flex-col gap-4">
                  {dossier.auditLogs.map((log, idx) => {
                    const act = String(log.action || "").toUpperCase();
                    const dotCol =
                        act.includes("INCOMPLETE") || act.includes("SUPPLEMENT")
                            ? "bg-rose-500"
                            : act.includes("CONFIRM") || act.includes("READY")
                                ? "bg-emerald-500"
                                : act.includes("OCR") || act.includes("DMN")
                                    ? "bg-sky-500"
                                    : "bg-slate-400";
                    return (
                        <div key={log.auditLogId || idx} className="relative">
                    <span
                        className={`absolute -left-[25px] top-1 size-3 rounded-full ring-4 ring-white ${dotCol}`}
                        aria-hidden="true"
                    />
                          <div className="flex flex-wrap items-center justify-between gap-2">
                      <span className="text-[12px] font-semibold text-slate-900">
                        {log.actor || "Hệ thống"}
                      </span>
                            <span className="text-[10px] font-mono text-slate-400 tabular-nums">
                        {formatDateTimeVi(log.createdAt)}
                      </span>
                          </div>
                          <span className="inline-block mt-0.5 px-1.5 py-0.5 rounded bg-slate-100 text-[10px] font-mono text-slate-600">
                      {log.action}
                    </span>
                          <p className="text-[12px] text-slate-600 mt-1 leading-snug">
                            {log.details}
                          </p>
                        </div>
                    );
                  })}
                </div>
              </section>
          )}
        </div>

        <ConfirmHandoffModal
            isOpen={confirmOpen}
            onClose={() => setConfirmOpen(false)}
            dossier={dossier}
            reviewerName={user?.fullName || "Alex Morgan"}
            onConfirm={handleConfirmHandoff}
            onReloadLatest={handleReloadLatestVersion}
        />

        <RequestSupplementModal
            isOpen={supplementOpen}
            onClose={() => setSupplementOpen(false)}
            dossier={dossier}
            onSubmit={handleRequestSupplement}
        />
      </AppLayout>
  );
}
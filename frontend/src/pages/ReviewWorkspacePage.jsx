
import { useEffect, useMemo, useState } from "react";
import { useNavigate, useParams } from "react-router-dom";
import {
  AlertTriangle,
  ArrowRight,
  CheckCircle2,
  ChevronRight,
  CircleAlert,
  CircleCheck,
  Clock,
  Eye,
  History,
  Lock,
} from "lucide-react";
import AppLayout from "../components/AppLayout";
import ConfirmHandoffModal from "../components/ConfirmHandoffModal";
import DocumentPreviewCanvas from "../components/DocumentPreviewCanvas";
import RequestSupplementModal from "../components/RequestSupplementModal";
import {
  CompletenessStatusBadge,
  DocStatusBadge,
} from "../components/StatusBadge";
import {
  DISCLAIMER_TEXT,
  DOC_TYPE_META,
  REQUIRED_DOC_ORDER,
  normalizeDocStatus,
  normalizeDocType,
  normalizePageAnchor,
} from "../constants/statusCodes";
import { useAuth } from "../context/AuthContext";
import { useDossiers } from "../context/DossierContext";
import { useToast } from "../context/ToastContext";

function formatDateTimeVi(isoStr) {
  if (!isoStr) return "19/11/2026 14:32";
  const dt = new Date(isoStr);
  if (Number.isNaN(dt.getTime())) return isoStr;
  return new Intl.DateTimeFormat("vi-VN", {
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit",
  }).format(dt);
}
// SUB-305.6: Display reason returned by Backend
function getDocumentReason(doc, status) {
  if (
    typeof doc.reason === "string" &&
    doc.reason.trim()
  ) {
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

export default function ReviewWorkspacePage() {
  const { applicationId } = useParams();
  const navigate = useNavigate();
  const { user } = useAuth();
  const { showToast } = useToast();
  const {
    getDossier,
    fetchDossierDetail,
    fileUrlsByFileId,
    useMockApi,
    confirmHandoff,
    requestSupplement,
  } = useDossiers();

  // SUB-305.5: Đảm bảo hiển thị đúng hồ sơ
  const dossier = getDossier(applicationId) || null;

  const [selectedFileId, setSelectedFileId] = useState(null);
  const [currentPage, setCurrentPage] = useState(1);
  const [actualPageCounts, setActualPageCounts] = useState({});
  const [highlightPulse, setHighlightPulse] = useState(false);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [supplementOpen, setSupplementOpen] = useState(false);
  const [actionSuccessMsg, setActionSuccessMsg] = useState("");

  useEffect(() => {
    if (applicationId && !useMockApi) {
      fetchDossierDetail(applicationId).catch(() => {});
    }
  }, [applicationId, useMockApi]);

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

    const hasUnclassifiedDocuments = docs.some(
      (doc) => normalizeDocType(doc.docType) === "UNKNOWN"
    );

    docs.forEach((doc) => {
      const normalizedType = normalizeDocType(doc.docType);

      if (
        REQUIRED_DOC_ORDER.includes(normalizedType) &&
        !byType.has(normalizedType)
      ) {
        byType.set(normalizedType, doc);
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
        status: hasUnclassifiedDocuments
          ? "PENDING"
          : "MISSING_DOCUMENT",
        reason: hasUnclassifiedDocuments
          ? `Chưa xác định được tài liệu ${meta.shortTitle}.`
          : `Khách hàng chưa tải lên tệp ${meta.shortTitle}.`,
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
      pageAnchor: normalizePageAnchor(
        doc.pageAnchor,
        getPageCount(doc)
      ),
      document: doc,
    };
  });
  extras.forEach((doc, idx) => {
    const status = normalizeDocStatus(doc.status);
    const docType = normalizeDocType(doc.docType);

    ordered.push({
      key: doc.fileId || `extra-${idx}`,
      title:
        docType === "UNKNOWN"
          ? `Chưa phân loại: ${doc.fileName}`
          : `Tài liệu bổ sung: ${doc.fileName}`,
      docType,
      status,
      reason: getDocumentReason(doc, status),
      pageAnchor: normalizePageAnchor(
        doc.pageAnchor,
        doc.pageCount
      ),
      document: doc,
    });
  });

    return ordered;
  }, [dossier,actualPageCounts]);

  // Select default document (prefer first error doc if any, else first doc)
  useEffect(() => {
    if (!checklistItems.length) return;
    const errorItem = checklistItems.find(
      (i) =>
        i.document &&
        i.status !== "VALID" &&
        i.status !== "PENDING"
    );
    const initial =
      errorItem || checklistItems.find((i) => i.document) || null;
    if (initial?.document) {
      setSelectedFileId(initial.document.fileId);
      setCurrentPage(
        initial.status !== "VALID" &&
        initial.status !== "PENDING"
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
    (i) => i.status === "VALID"
  ).length;
  const pendingCount = checklistItems.filter(
    (i) => i.status === "PENDING"
  ).length;

  const issueCount = checklistItems.filter(
    (i) =>
      i.status !== "VALID" &&
      i.status !== "PENDING"
  ).length;

  // SUB-305.6: Navigate to the document error page
  const handleJumpToPage = (item) => {
    if (!item.document) return;

    const hasError =
      item.status !== "VALID" &&
      item.status !== "PENDING";

    const targetPage = hasError
      ? item.pageAnchor
      : null;

    setSelectedFileId(item.document.fileId);
    setCurrentPage(targetPage ?? 1);

    setHighlightPulse(targetPage !== null);

    if (targetPage !== null) {
      window.setTimeout(
        () => setHighlightPulse(false),
        1400
      );
    }
  };


const handleConfirmHandoff = async (note) => {
  setActionSuccessMsg("");

  const result = await confirmHandoff(dossier.applicationId, {
    reviewerName: user?.fullName || "Alex Morgan",
    note,
  });

  if (useMockApi || result?.state === "COMPLETED") {
    const msg = `Đã xác nhận bàn giao hồ sơ ${dossier.applicationId} thành công`;
    setActionSuccessMsg(msg);
    showToast("Bàn giao tín dụng thành công", msg, "success");
    return;
  }

  if (result?.httpStatus === 202) {
    const msg =
      `Backend đã tiếp nhận yêu cầu xác nhận hồ sơ ${dossier.applicationId}. ` +
      `Trạng thái: ${result.state || "PENDING"}. Chưa hoàn tất bàn giao.`;
    setActionSuccessMsg(msg);
    showToast("Đã tiếp nhận xác nhận (202)", msg, "info");
    return;
  }

  throw new Error("Phản hồi xác nhận từ Backend không hợp lệ.");
};


  const handleRequestSupplement = async (reason) => {
    const missingDocuments = checklistItems
      .filter((i) => i.status !== "VALID")
      .map((i) => i.docType);
    await requestSupplement(dossier.applicationId, {
      reviewerName: user?.fullName || "Alex Morgan",
      reason,
      missingDocuments,
    });
    const msg = `Đã gửi yêu cầu bổ sung cho hồ sơ ${dossier.applicationId} (INCOMPLETE).`;
    setActionSuccessMsg(msg);
    showToast("Đã gửi yêu cầu bổ sung", msg, "warning");
  };

  const isAlreadyReady =
    dossier.completenessStatus === "READY_FOR_CREDIT_REVIEW";
  const isIncomplete = dossier.completenessStatus === "INCOMPLETE";

  const handleSelectTabDocument = (doc, targetPage = 1) => {
    setSelectedFileId(doc.fileId);
    setCurrentPage(targetPage || 1);
  };

  return (
    <AppLayout>
      <div className="flex flex-col gap-6 w-full max-w-[1600px] mx-auto">
        {/* Breadcrumbs */}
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

        {/* Heading & Actions */}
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

          <div className="flex flex-wrap items-center gap-2.5">
            <button
              type="button"
              onClick={() => setSupplementOpen(true)}
              className={`h-11 px-4 rounded-xl text-[13px] font-semibold inline-flex items-center gap-2 transition-colors ${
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
              onClick={() => setConfirmOpen(true)}
              className={`h-11 px-5 rounded-xl text-[13px] font-semibold inline-flex items-center gap-2 transition-colors ${
                isIncomplete
                  ? "bg-slate-200 hover:bg-slate-300/80 text-slate-600"
                  : "bg-sky-700 hover:bg-sky-800 text-white shadow-sm"
              }`}
            >
              {isIncomplete && <Lock className="size-3.5" aria-hidden="true" />}
              <span>
                {isIncomplete
                  ? "Xác nhận bàn giao (Chưa đủ điều kiện)"
                  : "Xác nhận & Chuyển xử lý"}
              </span>
              {!isIncomplete && (
                <ArrowRight className="size-4" aria-hidden="true" />
              )}
            </button>
          </div>
        </div>

        {(actionSuccessMsg || isAlreadyReady) && (
          <div className="rounded-[10px] border border-[#BBF7D0] bg-[#F0FDF4] px-4 py-3 flex items-center gap-2.5 text-[12px] text-[#15803D]">
            <CheckCircle2 className="size-4 shrink-0" />
            <span>
              {actionSuccessMsg ||
                "Hồ sơ này đang ở trạng thái READY_FOR_CREDIT_REVIEW (Sẵn sàng thẩm định tín dụng)."}
            </span>
          </div>
        )}

        {/* Main 2-Column Review Workspace */}
        <div className="grid grid-cols-1 lg:grid-cols-[435px_1fr] gap-6 items-stretch">
          {/* Left Checklist Card */}
          <section className="bg-white border border-[#E2E8F0] rounded-[12px] flex flex-col justify-between overflow-hidden">
            <div>
              {/* Checklist Heading + Coverage Progress */}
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

                {/* Evaluation Timestamp */}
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

              {/* 4 Checklist Cards */}
              <div className="p-[18px] pb-3 flex flex-col gap-3">
                {checklistItems.map((item) => {
                  const isValid = item.status === "VALID";
                  const isError =
                    item.status === "PERIOD_GAP" ||
                    item.status === "MISSING_BACK_SIDE" ||
                    item.status === "MISSING_DOCUMENT";
                  const isSelected =
                    item.document && item.document.fileId === activeDoc?.fileId;

                  const cardBorder = isValid
                    ? "border-[#BBF7D0] bg-white"
                    : isError
                    ? "border-[#FECACA] bg-[#FEF2F2]/40"
                    : "border-[#FDE68A] bg-[#FFFBEB]/40";

                  return (
                    <div
                      key={item.key}
                      onClick={() => handleJumpToPage(item)}
                      className={`rounded-[10px] border p-4 flex flex-col gap-2.5 transition-all ${cardBorder} ${
                        item.document ? "cursor-pointer hover:shadow-xs" : ""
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
                      {/* Metadata Strip: OCR Confidence + SHA-256 Verified (or Missing) */}
                      <div className="flex flex-wrap items-center justify-between gap-2 pt-2 border-t border-slate-100 text-[10px]">
                        <div className="flex items-center gap-1.5 font-mono">
                          {item.document ? (
                            <>
                              {typeof item.document.confidence === "number" && (
                                <span className="px-1.5 py-0.5 rounded bg-slate-100 text-slate-700 font-semibold tabular-nums">
                                  OCR {Math.round(item.document.confidence <= 1 ? item.document.confidence * 100 : item.document.confidence)}%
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

                    </div>
                  );
                })}
              </div>
            </div>

            {/* Bottom Disclaimer Box matching Figma */}
            <div className="px-[18px] pt-1 pb-4">
              <div className="bg-[#FFFBEB] border border-[#FDE68A] rounded-[8px] px-3 py-2.5">
                <p className="text-[11px] font-medium text-[#92400E] leading-[1.45]">
                  {DISCLAIMER_TEXT}
                </p>
              </div>
            </div>
          </section>

          {/* Right PDF Viewer */}
          <section className="min-h-[736px]">
            <DocumentPreviewCanvas
              key={JSON.stringify([
                dossier.applicationId,
                dossier.version,
                activeDoc?.fileId,
                activeDoc?.fileHashSha256,
                useMockApi,
                activeDoc ? fileUrlsByFileId[activeDoc.fileId] : null,
              ])}
              applicationId={dossier.applicationId}
              applicantName={dossier.applicantName}
              document={activeDoc}
              documents={dossier.documents || []}
              onSelectDocument={handleSelectTabDocument}
              currentPage={currentPage}
              onPageChange={setCurrentPage}
              localFileUrl={
                activeDoc ? fileUrlsByFileId[activeDoc.fileId] : null
              }
              useMockApi={useMockApi}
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
                  prev[key] === count
                  ? prev
                  : { ...prev, [key]: count }
                );
              }}
            />
          </section>
        </div>

        {/* Vertical Audit Trail & Version Timeline */}
        {dossier.auditLogs?.length > 0 && (
          <section className="bg-white border border-slate-200 rounded-2xl p-6 shadow-card">
            <div className="flex items-center justify-between mb-5">
              <div className="flex items-center gap-2 text-[14px] font-bold text-slate-900">
                <History className="size-4 text-sky-600" aria-hidden="true" />
                <span>Lịch sử Phiên bản &amp; Nhật ký kiểm toán (Audit Trail)</span>
              </div>
              <span className="text-[11px] font-mono text-slate-400 tabular-nums">
                {dossier.auditLogs.length} sự kiện
              </span>
            </div>
            <div className="relative pl-5 border-l-2 border-slate-200 flex flex-col gap-4">
              {dossier.auditLogs.map((log, idx) => {
                const act = String(log.action || "").toUpperCase();
                const dotCol = act.includes("INCOMPLETE") || act.includes("SUPPLEMENT")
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

      {/* Screen 7: Confirm & Handoff Note Modal */}
      <ConfirmHandoffModal
        isOpen={confirmOpen}
        onClose={() => setConfirmOpen(false)}
        dossier={dossier}
        reviewerName={user?.fullName || "Alex Morgan"}
        onConfirm={handleConfirmHandoff}
      />

      {/* Supplement Request Modal */}
      <RequestSupplementModal
        isOpen={supplementOpen}
        onClose={() => setSupplementOpen(false)}
        dossier={dossier}
        onSubmit={handleRequestSupplement}
      />
    </AppLayout>
  );
}

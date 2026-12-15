
import { useEffect, useState } from "react";
import { Document, Page, pdfjs } from "react-pdf";
import {
  AlertTriangle,
  ChevronLeft,
  ChevronRight,
  Download,
  Maximize2,
  Minimize2,
  Minus,
  Plus,
  RotateCw,
} from "lucide-react";
import {
   normalizeDocStatus,
   normalizeDocType,
   normalizePageAnchor,
} from "../constants/statusCodes";
import { getDocumentFile } from "../services/dossierApi";

pdfjs.GlobalWorkerOptions.workerSrc = new URL(
  "pdfjs-dist/build/pdf.worker.min.mjs",
  import.meta.url
).toString();

export default function DocumentPreviewCanvas({
  applicationId,
  applicantName,
  document,
  documents = [],
  onSelectDocument,
  currentPage,
  onPageChange,
  localFileUrl,
  useMockApi,
  highlightPulse,
  onPageCountKnown,
}) {
  const [zoom, setZoom] = useState(100);
  const [rotation, setRotation] = useState(0);
  const [fullscreen, setFullscreen] = useState(false);
  const [fileUrl, setFileUrl] = useState(null);
  const [fileType, setFileType] = useState("");
  const [loading, setLoading] = useState(!useMockApi && !!document);
  const [error, setError] = useState("");
  const [numPages, setNumPages] = useState(null);

  useEffect(() => {
    setZoom(100);
    setRotation(0);
  }, [document?.fileId]);

  useEffect(() => {
    if (!fullscreen) return;
    const onKey = (e) => {
      if (e.key === "Escape") setFullscreen(false);
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [fullscreen]);

  // SUB-305.5: Load real document from Backend
  useEffect(() => {
    if (!document || useMockApi) return;

    const controller = new AbortController();
    let objectUrl;

    setFileUrl(null);
    setFileType("");
    setNumPages(null);
    setError("");
    setLoading(true);

    getDocumentFile(applicationId, document.fileId, controller.signal)
      .then((blob) => {
        if (controller.signal.aborted) return;
        objectUrl = URL.createObjectURL(blob);
        setFileUrl(objectUrl);
        setFileType(blob.type);
      })
      .catch((err) => {
        if (controller.signal.aborted) return;
        setError(
          err.response?.status === 404
            ? "Không tìm thấy tệp tài liệu."
            : err.response?.status === 401 || err.response?.status === 403
            ? "Không có quyền truy cập tài liệu."
            : "Không thể tải tệp tài liệu."
        );
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });

    return () => {
      controller.abort();
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [applicationId, document?.fileId, useMockApi]);

  const ext = document?.fileName?.split(".").pop()?.toUpperCase() || "";
  const mime = (fileType || document?.contentType || "")
    .split(";")[0].trim().toLowerCase();
  const unknownMime = !mime || mime === "application/octet-stream";

  const isImage =
    ["image/png", "image/jpeg", "image/jpg"].includes(mime) ||
    (unknownMime && ["PNG", "JPG", "JPEG"].includes(ext));

  const isPdf =
    mime === "application/pdf" || (unknownMime && ext === "PDF");

  const resolvedFileUrl = useMockApi ? localFileUrl : fileUrl;
  const mockOnly = useMockApi && !localFileUrl;

  const totalPages = mockOnly
    ? Math.max(document?.pageCount || 1, document?.pageAnchor || 1, 1)
    : isImage ? 1 : numPages || 1;

  const page = Math.max(1, Math.min(currentPage || 1, totalPages));
  const canNavigate = !loading && !error && (mockOnly || !!numPages);

  useEffect(() => {
    if (!mockOnly && resolvedFileUrl && (isImage || numPages) && currentPage !== page) {
      onPageChange(page);
    }
  }, [mockOnly, resolvedFileUrl, isImage, numPages, currentPage, page, onPageChange]);

  if (!document) {
    return (
      <div className="bg-white border border-[#E2E8F0] rounded-[12px] h-full min-h-[640px] flex items-center justify-center text-[#64748B] text-[13px]">
        Chọn một chứng từ bên trái để xem nội dung.
      </div>
    );
  }

  const docType = normalizeDocType(document.docType);
  const docStatus = normalizeDocStatus(document.status);
  // SUB-305.6: Only highlight a valid error page
  const isDocumentError =
    docStatus !== "VALID" && docStatus !== "PENDING";

  const isPageCountKnown =
    mockOnly || isImage || (isPdf && numPages !== null);

  const errorPageAnchor = normalizePageAnchor(
    document.pageAnchor,
    isPageCountKnown ? totalPages : document.pageCount
  );

  const isErrorAtThisPage =
     isDocumentError &&
     isPageCountKnown &&
     !loading &&
     !error &&
     errorPageAnchor !== null &&
     page === errorPageAnchor;

  const handleDownload = () => {
    if (resolvedFileUrl) {
      const a = window.document.createElement("a");
      a.href = resolvedFileUrl;
      a.download = document.fileName || "document.pdf";
      a.click();
      return;
    }

    if (!mockOnly) return;

    const content = [
      `MERIDIAN BANK - BAN SAO MINH HOA CHUNG TU`,
      `Ma ho so: ${applicationId}`,
      `Khach hang: ${applicantName}`,
      `Ten tep: ${document.fileName}`,
      `Loai giay to: ${docType}`,
      `Trang thai: ${docStatus}`,
      `Ly do: ${document.reason || "Hop le"}`,
      `SHA-256: ${document.fileHashSha256}`,
    ].join("\n");
    const blob = new Blob([content], { type: "text/plain;charset=utf-8" });
    const url = URL.createObjectURL(blob);
    const a = window.document.createElement("a");
    a.href = url;
    a.download = `${document.fileName || "document"}.txt`;
    a.click();
    URL.revokeObjectURL(url);
  };

  return (
    <div
      className={`${
        fullscreen
          ? "fixed inset-4 z-[85] shadow-elevated"
          : "h-full min-h-[700px] shadow-card w-full min-w-0"
      } bg-white border border-slate-200 rounded-2xl overflow-hidden flex flex-col`}
    >
      {/* Multi-File Switcher Tabs (Meridian v2.0) */}
      {documents.length > 0 && onSelectDocument && (
        <div className="bg-[#070E1D] px-3 pt-2.5 flex items-center gap-1.5 overflow-x-auto max-w-full border-b border-slate-800 shrink-0">
          {documents.map((doc) => {
            const active = doc.fileId === document.fileId;
            const st = normalizeDocStatus(doc.status || doc.aiStatus);
            const hasErr = st !== "VALID" && st !== "PENDING";
            const anchor = normalizePageAnchor(doc.pageAnchor, doc.pageCount);
            return (
              <button
                key={doc.fileId}
                type="button"
                onClick={() => onSelectDocument(doc, anchor || 1)}
                title={doc.fileName}
                className={`px-3 py-2 rounded-t-xl text-[12px] font-medium flex items-center gap-2 shrink-0 transition-colors ${
                  active
                    ? "bg-[#16233A] text-white font-semibold border-t-2 border-sky-400"
                    : "text-slate-400 hover:text-slate-200 hover:bg-[#0F172A]"
                }`}
              >
                <span
                  className={`size-2 rounded-full shrink-0 ${
                    hasErr ? "bg-rose-500" : "bg-emerald-400"
                  }`}
                />
                <span className="truncate max-w-[140px]">{doc.fileName}</span>
                {hasErr && anchor && (
                  <span className="px-1.5 py-0.5 rounded bg-rose-500/20 text-rose-300 text-[10px] font-bold tabular-nums">
                    Tr.{anchor}
                  </span>
                )}
              </button>
            );
          })}
        </div>
      )}

      {/* Advanced Dark PDF Toolbar */}
      <div className="bg-[#16233A] text-slate-200 px-3.5 py-2.5 flex flex-wrap items-center justify-between gap-2 text-[12px] shrink-0">
        <div className="flex items-center gap-1.5">
          <button
            type="button"
            disabled={!canNavigate || page <= 1}
            onClick={() => onPageChange(Math.max(1, page - 1))}
            className="p-1 rounded hover:bg-white/10 disabled:opacity-40"
            title="Trang trước"
            aria-label="Trang trước"
          >
            <ChevronLeft className="size-4" aria-hidden="true" />
          </button>
          <span className="font-mono text-white font-semibold px-1.5 tabular-nums">
            Trang {page} / {totalPages}
          </span>
          <button
            type="button"
            disabled={!canNavigate || page >= totalPages}
            onClick={() => onPageChange(Math.min(totalPages, page + 1))}
            className="p-1 rounded hover:bg-white/10 disabled:opacity-40"
            title="Trang tiếp"
            aria-label="Trang tiếp"
          >
            <ChevronRight className="size-4" aria-hidden="true" />
          </button>

          {totalPages <= 12 && (
            <div className="hidden sm:flex items-center gap-1 ml-2 pl-2 border-l border-slate-700">
              {Array.from({ length: totalPages }, (_, i) => i + 1).map((p) => {
                const isErrP = isDocumentError && errorPageAnchor === p;
                return (
                  <button
                    key={p}
                    type="button"
                    disabled={!canNavigate}
                    onClick={() => onPageChange(p)}
                    title={
                      isErrP ? `Trang ${p} có lỗi Page Anchor` : `Trang ${p}`
                    }
                    className={`size-5 rounded text-[10px] font-mono font-bold transition-colors tabular-nums ${
                      page === p
                        ? "bg-sky-500 text-white"
                        : isErrP
                        ? "bg-rose-500/30 text-rose-300 border border-rose-500/60"
                        : "bg-white/5 text-slate-400 hover:bg-white/10"
                    }`}
                  >
                    {p}
                  </button>
                );
              })}
            </div>
          )}
        </div>

        <div className="flex flex-wrap items-center gap-1.5">
          <button
            type="button"
            onClick={() => setZoom((z) => Math.max(70, z - 10))}
            className="p-1 rounded hover:bg-white/10"
            title="Thu nhỏ"
            aria-label="Thu nhỏ"
          >
            <Minus className="size-3.5" aria-hidden="true" />
          </button>
          <span className="font-mono w-11 text-center text-white tabular-nums">
            {zoom}%
          </span>
          <button
            type="button"
            onClick={() => setZoom((z) => Math.min(140, z + 10))}
            className="p-1 rounded hover:bg-white/10"
            title="Phóng to"
            aria-label="Phóng to"
          >
            <Plus className="size-3.5" aria-hidden="true" />
          </button>

          <button
            type="button"
            onClick={() => setRotation((r) => (r + 90) % 360)}
            className="ml-1 px-2.5 py-1 rounded bg-white/10 hover:bg-white/15 text-[11px] inline-flex items-center gap-1.5 transition-colors"
            title="Xoay trang 90°"
          >
            <RotateCw className="size-3.5" aria-hidden="true" />
            Xoay
          </button>
          <button
            type="button"
            onClick={() => {
              setZoom(100);
              setRotation(0);
            }}
            className="px-2.5 py-1 rounded bg-white/10 hover:bg-white/15 text-[11px] transition-colors"
            title="Đặt lại tỷ lệ 100%"
          >
            Vừa khung
          </button>
          <button
            type="button"
            onClick={() => setFullscreen((f) => !f)}
            className="px-2.5 py-1 rounded bg-white/10 hover:bg-white/15 text-[11px] inline-flex items-center gap-1.5 transition-colors"
            title="Toàn màn hình (Esc để thoát)"
          >
            {fullscreen ? (
              <Minimize2 className="size-3.5" aria-hidden="true" />
            ) : (
              <Maximize2 className="size-3.5" aria-hidden="true" />
            )}
            {fullscreen ? "Thu gọn" : "Toàn màn hình"}
          </button>
          <button
            type="button"
            onClick={handleDownload}
            disabled={loading || !!error || (!resolvedFileUrl && !mockOnly)}
            className="ml-1 px-3 py-1 rounded-lg bg-sky-600 hover:bg-sky-500 text-white font-semibold text-[11px] inline-flex items-center gap-1.5 transition-colors disabled:opacity-40"
          >
            <Download className="size-3.5" aria-hidden="true" />
            <span>Tải xuống</span>
          </button>
        </div>
      </div>

      {/* Document Canvas */}
      <div className="bg-[#CBD5E1]/45 flex-1 p-5 overflow-auto flex flex-col items-center gap-4 min-h-[600px]">
      {/* SUB-305.6: Missing or invalid error page */}
        {isDocumentError &&
          errorPageAnchor === null && (
            <div
              role="status"
              className="w-full max-w-[760px] rounded-[8px] border border-[#FDE68A] bg-[#FFFBEB] px-3.5 py-2.5 flex items-center gap-2.5 text-[12px] text-[#B45309]"
              >
                <AlertTriangle className="size-4 shrink-0" />

                <span>
                  <strong>Không xác định được trang lỗi.</strong>
                  {" "}
                  Vui lòng kiểm tra tài liệu thủ công.
                </span>
              </div>
            )}
        {isErrorAtThisPage && (
          <div
            className={`w-full max-w-[760px] rounded-[8px] border border-[#FECACA] bg-[#FEF2F2] px-3.5 py-2.5 flex items-center gap-2.5 text-[12px] text-[#DC2626] transition-all ${
              highlightPulse ? "ring-4 ring-[#DC2626]/25 scale-[1.01]" : ""
            }`}
          >
            <AlertTriangle className="size-4 shrink-0" />
            <span>
              <strong>Page Anchor (Trang {page}):</strong>{" "}
              {document.reason}
            </span>
          </div>
        )}

        {loading ? (
          <p role="status" className="p-5 text-[#64748B]">
            Đang tải tài liệu...
          </p>
        ) : error ? (
          <div role="alert" className="w-full rounded-lg border border-red-200 bg-red-50 p-5 text-red-700">
            {error}
          </div>
        ) : resolvedFileUrl ? (
          isImage ? (
            <div className="bg-white p-3 rounded-lg shadow-sm border border-[#E2E8F0] overflow-auto max-w-full">
              <img
                src={resolvedFileUrl}
                alt={document.fileName}
                style={{
                  width: `${(540 * zoom) / 100}px`,
                  transform: `rotate(${rotation}deg)`,
                }}
                className="h-auto block mx-auto transition-transform duration-200 origin-center"
                onError={() => setError("Tệp ảnh bị lỗi hoặc không thể đọc.")}
              />
            </div>
          ) : isPdf ? (
            <div className="bg-white p-3 rounded-lg shadow-sm border border-[#E2E8F0] overflow-auto max-w-full">
              <Document
                file={resolvedFileUrl}
                loading="Đang đọc tài liệu PDF..."
                onLoadSuccess={({ numPages }) =>{
                  setNumPages(numPages);
                  onPageCountKnown?.(numPages);
                }}
                onLoadError={() => setError("Tệp PDF bị lỗi hoặc không thể đọc.")}
                onPassword={() => setError("Tệp PDF được bảo vệ bằng mật khẩu.")}
              >
                {numPages && (
                  <Page
                    pageNumber={page}
                    width={540}
                    scale={zoom / 100}
                    rotate={rotation}
                    renderTextLayer={false}
                    renderAnnotationLayer={false}
                    onLoadError={() => setError("Không thể đọc trang PDF.")}
                    onRenderError={() => setError("Không thể hiển thị trang PDF.")}
                  />
                )}
              </Document>
            </div>
          ) : (
            <p role="alert" className="text-[#DC2626]">
              Định dạng tài liệu không được hỗ trợ.
            </p>
          )
        ) : mockOnly ? (
          <IllustrativeMockDocument
            applicationId={applicationId}
            applicantName={applicantName}
            document={document}
            docType={docType}
            docStatus={docStatus}
            currentPage={page}
            totalPages={totalPages}
            zoom={zoom}
            highlightPulse={highlightPulse}
          />
        ) : (
          <p className="text-[#64748B]">Không có tài liệu để hiển thị.</p>
        )}
      </div>
    </div>
  );
}

function IllustrativeMockDocument({
  applicationId,
  applicantName,
  document,
  docType,
  docStatus,
  currentPage,
  totalPages,
  zoom,
  highlightPulse,
}) {
  const isErrorAnchor = docStatus !== "VALID" && currentPage === document.pageAnchor;

  return (
    <div
      style={{ transform: `scale(${zoom / 100})`, transformOrigin: "top center" }}
      className={`w-full max-w-[760px] bg-white border border-[#E2E8F0] rounded-[6px] shadow-[0_4px_16px_rgba(15,23,42,0.08)] p-[30px] flex flex-col gap-5 text-[#0F172A] transition-all ${
        highlightPulse && isErrorAnchor ? "ring-4 ring-[#DC2626]/30" : ""
      }`}
    >
      {/* Letterhead */}
      <div className="flex items-start justify-between border-b border-[#E2E8F0] pb-4">
        <div>
          <div className="text-[16px] font-bold tracking-tight text-[#0F172A]">
            meridian
          </div>
          <div className="text-[10px] text-[#64748B] mt-0.5">
            NGÂN HÀNG MINH HỌA · CN. TP. HỒ CHÍ MINH
          </div>
        </div>
        <span className="text-[9px] uppercase tracking-wider text-[#64748B] bg-[#F8FAFC] border border-[#E2E8F0] px-2 py-1 rounded">
          TÀI LIỆU MẪU / PHỤC VỤ RÀ SOÁT
        </span>
      </div>

      {docType === "BANK_STATEMENT" ? (
        <>
          <div className="text-center">
            <h4 className="text-[16px] font-bold tracking-tight uppercase">
              SAO KÊ TÀI KHOẢN NHẬN LƯƠNG
            </h4>
            <p className="text-[11px] text-[#64748B] mt-1">
              Kỳ đối chiếu: 01/08/2026 – 31/10/2026 · Đơn vị tiền tệ: VNĐ
            </p>
          </div>

          <div className="grid grid-cols-[120px_1fr] gap-y-2 text-[11px]">
            <span className="text-[#64748B]">Tên chủ tài khoản:</span>
            <span className="font-semibold uppercase">{applicantName}</span>
            <span className="text-[#64748B]">Số tài khoản:</span>
            <span className="font-medium">•••• •••• 0123 (tài khoản mẫu)</span>
            <span className="text-[#64748B]">Đơn vị trả lương:</span>
            <span className="font-medium">Công ty TNHH Minh Họa</span>
          </div>

          <div className="border border-[#E2E8F0] rounded-md overflow-hidden text-[11px]">
            <div className="grid grid-cols-[72px_1fr_90px_90px] bg-[#F8FAFC] border-b border-[#E2E8F0] px-2.5 py-2 font-semibold text-[#475569]">
              <span>Ngày GD</span>
              <span>Nội dung giao dịch</span>
              <span className="text-right">Ghi có (VNĐ)</span>
              <span className="text-right">Số dư (VNĐ)</span>
            </div>

            {docStatus === "PERIOD_GAP" && currentPage === document.pageAnchor && (
              <div className="bg-[#FEF2F2] border-y-2 border-dashed border-[#DC2626] px-3 py-3 flex flex-col gap-1.5">
                <div className="flex items-center justify-between text-[#DC2626] font-semibold">
                  <span>THÁNG {document.missingPeriod || "08/2026"}</span>
                  <span>Chưa có dữ liệu sao kê</span>
                </div>
                <span className="inline-block w-fit rounded bg-[#FECACA]/70 px-2 py-0.5 text-[10px] font-semibold text-[#B91C1C]">
                  {document.reason || "Phát hiện thiếu sao kê tháng 08/2026"}
                </span>
              </div>
            )}

            <div className="grid grid-cols-[72px_1fr_90px_90px] px-2.5 py-2.5 border-b border-[#F1F5F9]">
              <span className="text-[#64748B]">05/09/2026</span>
              <span>Nhận lương tháng 09/2026</span>
              <span className="text-right font-medium text-[#15803D]">25.000.000</span>
              <span className="text-right">31.450.000</span>
            </div>
            <div className="grid grid-cols-[72px_1fr_90px_90px] px-2.5 py-2.5 border-b border-[#F1F5F9]">
              <span className="text-[#64748B]">20/09/2026</span>
              <span>Chuyển khoản thanh toán</span>
              <span className="text-right text-[#64748B]">—</span>
              <span className="text-right">26.450.000</span>
            </div>
            <div className="grid grid-cols-[72px_1fr_90px_90px] px-2.5 py-2.5 border-b border-[#F1F5F9]">
              <span className="text-[#64748B]">05/10/2026</span>
              <span>Nhận lương tháng 10/2026</span>
              <span className="text-right font-medium text-[#15803D]">25.000.000</span>
              <span className="text-right">51.450.000</span>
            </div>
            <div className="grid grid-cols-[72px_1fr_90px_90px] px-2.5 py-2.5 border-b border-[#F1F5F9]">
              <span className="text-[#64748B]">22/10/2026</span>
              <span>Chuyển khoản thanh toán</span>
              <span className="text-right text-[#64748B]">—</span>
              <span className="text-right">43.950.000</span>
            </div>
            <div className="flex items-center justify-between bg-[#F8FAFC] px-2.5 py-2 font-semibold">
              <span>Tổng tiền lương ghi nhận</span>
              <span>
                {docStatus === "PERIOD_GAP" ? "50.000.000 (02 tháng)" : "75.000.000 (03 tháng)"}
              </span>
            </div>
          </div>
        </>
      ) : docType === "NATIONAL_ID" ? (
        <div className="flex flex-col gap-4">
          <div className="text-center">
            <h4 className="text-[15px] font-bold uppercase">
              CĂN CƯỚC CÔNG DÂN ({currentPage === 1 ? "MẶT TRƯỚC" : "MẶT SAU"})
            </h4>
            <p className="text-[11px] text-[#64748B] mt-1">
              Hồ sơ: {applicationId} · Chủ sở hữu: {applicantName}
            </p>
          </div>
          <div
            className={`border-2 rounded-xl p-5 flex flex-col gap-3 ${
              docStatus === "BLURRY"
                ? "border-[#F59E0B] bg-[#FFFBEB]/60 blur-[0.8px]"
                : docStatus === "MISSING_BACK_SIDE"
                ? "border-dashed border-[#DC2626] bg-[#FEF2F2]/60"
                : "border-[#CBD5E1] bg-[#F8FAFC]"
            }`}
          >
            <div className="flex justify-between text-[11px] font-semibold text-[#0284C7]">
              <span>CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM</span>
              <span>Số: 079099001234</span>
            </div>
            <div className="text-[12px] space-y-1.5">
              <p>
                <span className="text-[#64748B]">Họ và tên:</span>{" "}
                <strong className="uppercase">{applicantName}</strong>
              </p>
              <p>
                <span className="text-[#64748B]">Ngày sinh:</span> 12/05/1996 ·{" "}
                <span className="text-[#64748B]">Giới tính:</span> Nam
              </p>
              <p>
                <span className="text-[#64748B]">Nơi thường trú:</span> Quận 1, TP. Hồ Chí Minh
              </p>
            </div>
          </div>
          {isErrorAnchor && (
            <div className="rounded-lg border-2 border-dashed border-[#DC2626] bg-[#FEF2F2] p-3 text-[11px] text-[#B91C1C]">
              <strong>Cảnh báo OCR tại Trang {currentPage}:</strong> {document.reason}
            </div>
          )}
        </div>
      ) : docType === "LABOR_CONTRACT" ? (
        <div className="flex flex-col gap-4 text-[12px]">
          <div className="text-center">
            <h4 className="text-[15px] font-bold uppercase">HỢP ĐỒNG LAO ĐỘNG</h4>
            <p className="text-[11px] text-[#64748B]">
              Số: 108/2026/HĐLĐ · Thời hạn: Không xác định thời hạn
            </p>
          </div>
          <div className="space-y-2 leading-relaxed text-[#334155]">
            <p>
              <strong>Bên A (Người sử dụng lao động):</strong> Công ty TNHH Minh Họa
            </p>
            <p>
              <strong>Bên B (Người lao động):</strong> {applicantName}
            </p>
            <p>
              <strong>Mức lương chính thức:</strong> 25.000.000 VNĐ/tháng (Chuyển khoản qua ngân hàng)
            </p>
          </div>
          <div className="grid grid-cols-2 gap-4 pt-6 border-t border-[#E2E8F0] text-center">
            <div>
              <p className="font-semibold">NGƯỜI LAO ĐỘNG</p>
              <p className="text-[11px] text-[#15803D] mt-4 font-medium">
                (Đã ký) {applicantName}
              </p>
            </div>
            <div>
              <p className="font-semibold">ĐẠI DIỆN CÔNG TY</p>
              <p className="text-[11px] text-[#DC2626] mt-4 font-medium border border-[#FECACA] bg-[#FEF2F2] rounded px-2 py-1 inline-block">
                {docStatus === "MISSING_SIGNATURE"
                  ? "Chưa có chữ ký / dấu mộc đỏ"
                  : "Đã đóng dấu mộc đỏ & ký tên"}
              </p>
            </div>
          </div>
        </div>
      ) : (
        <div className="flex flex-col gap-4 text-[12px]">
          <div className="text-center">
            <h4 className="text-[15px] font-bold uppercase">
              ĐƠN ĐỀ NGHỊ VAY VỐN KIÊM PHƯƠNG ÁN TRẢ NỢ
            </h4>
            <p className="text-[11px] text-[#64748B]">
              Sản phẩm: Vay tín chấp tiêu dùng theo lương ({applicationId})
            </p>
          </div>
          <div className="space-y-2 text-[#334155]">
            <p>
              <strong>Họ tên người vay:</strong> {applicantName}
            </p>
            <p>
              <strong>Mục đích vay:</strong> Tiêu dùng cá nhân
            </p>
            <p>
              <strong>Cam kết của người vay:</strong> Tôi cam đoan toàn bộ giấy tờ
              cung cấp là trung thực và hợp pháp.
            </p>
          </div>
          <div className="pt-6 border-t border-[#E2E8F0] flex justify-end">
            <div className="text-center w-[220px]">
              <p className="font-semibold">NGƯỜI ĐỀ NGHỊ VAY VỐN</p>
              {docStatus === "MISSING_SIGNATURE" && isErrorAnchor ? (
                <div className="mt-3 border-2 border-dashed border-[#DC2626] bg-[#FEF2F2] rounded-md p-2.5 text-[11px] text-[#DC2626] font-semibold">
                  Thiếu chữ ký người vay ở trang cuối
                </div>
              ) : (
                <p className="text-[11px] text-[#15803D] mt-4 font-medium">
                  (Đã ký xác nhận) {applicantName}
                </p>
              )}
            </div>
          </div>
        </div>
      )}

      <div className="flex items-center justify-between text-[10px] text-[#64748B] pt-3 border-t border-[#F1F5F9]">
        <span>Dữ liệu minh họa phục vụ rà soát hồ sơ vay</span>
        <span>
          Trang {currentPage} / {totalPages}
        </span>
      </div>
    </div>
  );
}

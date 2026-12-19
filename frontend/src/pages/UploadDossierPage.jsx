import { useEffect, useMemo, useRef, useState } from "react";
import { useNavigate, useSearchParams } from "react-router-dom";
import {
  AlertCircle,
  ArrowRight,
  Check,
  CheckCircle2,
  ChevronRight,
  CloudUpload,
  Eye,
  FileText,
  X,
} from "lucide-react";
import AppLayout from "../components/AppLayout";
import ProgressStepper from "../components/ProgressStepper";
import { pdfjs } from "react-pdf";
import { PRODUCT_TYPES } from "../constants/statusCodes";
import { useAuth } from "../context/AuthContext";
import { useDossiers } from "../context/DossierContext";
import { useToast } from "../context/ToastContext";

pdfjs.GlobalWorkerOptions.workerSrc = new URL(
  "pdfjs-dist/build/pdf.worker.min.mjs",
  import.meta.url
).toString();

const MAX_FILES = 20;
const MAX_FILE_BYTES = 20 * 1024 * 1024;
const ACCEPTED_EXTENSIONS = ["pdf", "jpg", "jpeg", "png"];

const REQUIRED_SLOTS = [
  { type: "NATIONAL_ID", title: "1. CCCD / CMND (2 mặt)" },
  { type: "LABOR_CONTRACT", title: "2. Hợp đồng lao động" },
  { type: "BANK_STATEMENT", title: "3. Sao kê lương 03 tháng" },
  { type: "LOAN_APPLICATION", title: "4. Đơn đăng ký vay vốn" },
];

function formatBytes(bytes) {
  if (!bytes) return "0 KB";
  const mb = bytes / (1024 * 1024);
  if (mb >= 0.1) return `${mb.toFixed(1).replace(".", ",")} MB`;
  return `${Math.max(1, Math.round(bytes / 1024))} KB`;
}


async function inspectPdfEncryption(file) {
  let loadingTask;

  try {
    const data = await file.arrayBuffer();

    loadingTask = pdfjs.getDocument({ data });

    const pdf = await loadingTask.promise;

    await pdf.destroy();

    return {
      encrypted: false,
      code: null,
      reason: null,
    };
  } catch (err) {
    if (err?.name === "PasswordException") {
      return {
        encrypted: true,
        code: "ENCRYPTED",
        reason: "PDF được bảo vệ bằng mật khẩu, không thể đọc nội dung.",
      };
    }

    return {
      encrypted: false,
      code: "PDF_READ_ERROR",
      reason: "Không thể đọc cấu trúc PDF. Vui lòng kiểm tra lại tệp.",
    };
  } finally {
    if (loadingTask) {
      try {
        await loadingTask.destroy();
      } catch {
        // Loading task may already be closed.
      }
    }
  }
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
    return { type: "NATIONAL_ID", label: "CCCD 2 mặt" };
  }
  if (
    normalized.includes("hopdong") ||
    normalized.includes("hdld") ||
    normalized.includes("laodong") ||
    normalized.includes("labor") ||
    normalized.includes("contract")
  ) {
    return { type: "LABOR_CONTRACT", label: "Hợp đồng lao động" };
  }
  if (
    normalized.includes("saoke") ||
    normalized.includes("luong") ||
    normalized.includes("statement") ||
    normalized.includes("payslip") ||
    normalized.includes("bankstatement")
  ) {
    return { type: "BANK_STATEMENT", label: "Sao kê lương" };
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
    return { type: "LOAN_APPLICATION", label: "Đơn đăng ký vay" };
  }
  return { type: "OTHER", label: "Chứng từ đính kèm" };
}

export default function UploadDossierPage() {
  const { user } = useAuth();
  const { draftLoan, setDraftLoan, getDossier, submitUpload } = useDossiers();
  const { showToast } = useToast();
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const fileInputRef = useRef(null);

  const queryAppId = searchParams.get("applicationId");
  const isSupplementMode =
    searchParams.get("mode") === "supplement" || Boolean(queryAppId);
  const existingDossier = queryAppId ? getDossier(queryAppId) : null;
  const isOfficer = user?.role === "OFFICER";

  const [applicationId, setApplicationId] = useState(
    () =>
      queryAppId ||
      draftLoan.applicationId ||
      `APP-2026-${Math.floor(100 + Math.random() * 900)}`
  );
  const [applicantName, setApplicantName] = useState(
    existingDossier?.applicantName ||
      draftLoan.applicantName ||
      (isOfficer ? "Nguyễn Văn A" : user?.fullName || "Nguyễn Văn A")
  );
  const [files, setFiles] = useState([]);
  const [fileErrors, setFileErrors] = useState([]);
  const [dragActive, setDragActive] = useState(false);
  const [error, setError] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [uploadedResult, setUploadedResult] = useState(null);
  const [previewTarget, setPreviewTarget] = useState(null);

  const previewUrl = useMemo(() => {
    if (!previewTarget) return null;
    return URL.createObjectURL(previewTarget);
  }, [previewTarget]);

  useEffect(() => {
    return () => {
      if (previewUrl) URL.revokeObjectURL(previewUrl);
    };
  }, [previewUrl]);

  useEffect(() => {
    if (!previewTarget) return;
    const onKey = (e) => {
      if (e.key === "Escape") setPreviewTarget(null);
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [previewTarget]);

  const detectedByType = useMemo(() => {
    const map = new Map();
    files.forEach((f) => {
      const { type } = guessDocTypeFromName(f.name);
      if (type !== "OTHER" && !map.has(type)) {
        map.set(type, f);
      }
    });
    return map;
  }, [files]);

  const coverageCount = REQUIRED_SLOTS.filter((s) =>
    detectedByType.has(s.type)
  ).length;
  const coveragePct = Math.round((coverageCount / 4) * 100);

  const addValidatedFiles = async (incomingList) => {
    setError("");

    const incoming = Array.from(incomingList || []);
    if (incoming.length === 0) return;

    const availableSlots = Math.max(
      0,
      MAX_FILES - files.length - fileErrors.length
    );


    const acceptedFiles = incoming.slice(0, availableSlots);
    const rejectedByLimit = incoming.slice(availableSlots);

    const validToAdd = [];
    const rejectedFiles = rejectedByLimit.map((file) => ({
      fileName: file.name,
      size: file.size,
      reason: `Vượt quá giới hạn ${MAX_FILES} tệp trong một hồ sơ.`,
      code: "MAX_FILES_EXCEEDED",
    }));

    for (const file of acceptedFiles) {
      const ext = file.name.split(".").pop()?.toLowerCase() || "";

      if (!ACCEPTED_EXTENSIONS.includes(ext)) {
        rejectedFiles.push({
          fileName: file.name,
          reason: "Định dạng tệp không được hỗ trợ. Chỉ chấp nhận PDF, JPG, JPEG hoặc PNG.",
          code: "INVALID_FORMAT",
        });
        continue;
      }

      if (file.size > MAX_FILE_BYTES) {
        rejectedFiles.push({
          fileName: file.name,
          size: file.size,
          code: "FILE_TOO_LARGE",
          reason: "Kích thước tệp vượt quá giới hạn 20 MiB.",
        });
        continue;
      }

      if (ext === "pdf") {
        const inspection = await inspectPdfEncryption(file);

        if (inspection.encrypted) {
          rejectedFiles.push({
            fileName: file.name,
            size: file.size,
            code: "ENCRYPTED",
            reason: inspection.reason,
          });
          continue;
        }

        if (inspection.code === "PDF_READ_ERROR") {
          rejectedFiles.push({
            fileName: file.name,
            size: file.size,
            code: "PDF_READ_ERROR",
            reason: inspection.reason,
          });
          continue;
        }
      }

      validToAdd.push(file);
    }

    setFiles((prev) => [...prev, ...validToAdd]);
    setFileErrors((prev) => [...prev, ...rejectedFiles]);

    const messages = [];

    if (rejectedByLimit.length > 0) {
      const names = rejectedByLimit
        .map((file) => file.name)
        .join(", ");

      messages.push(
        `${rejectedByLimit.length} tệp vượt quá giới hạn ${MAX_FILES}: ${names}. Các tệp này không được ghi nhận vào hồ sơ.`
      );
    } 

    if (rejectedFiles.length > 0) {
      messages.push(
        `${rejectedFiles.length} tệp bị chặn do sai định dạng, dung lượng hoặc mã hóa. Vui lòng xem danh sách kiểm kê lỗi.`
      );
    }

    if (messages.length > 0) {
      setError(messages.join(" "));
    }

    if (validToAdd.length > 0) {
      showToast(
        `Đã tiếp nhận ${validToAdd.length} tệp hợp lệ`,
        "Các tệp bị chặn vẫn được ghi nhận trong danh sách kiểm kê.",
        "info"
      );
    }
  };

  const handleDrop = (e) => {
    e.preventDefault();
    setDragActive(false);
    addValidatedFiles(e.dataTransfer.files);
  };

  const handleRemoveFile = (index) => {
    setFiles((prev) => prev.filter((_, idx) => idx !== index));
  };

  const handleSaveDraft = () => {
    setDraftLoan({
      ...draftLoan,
      applicationId: applicationId.trim() || draftLoan.applicationId,
      applicantName: applicantName.trim() || draftLoan.applicantName,
      productType: PRODUCT_TYPES.UNSECURED_SALARIED_LOAN,
    });
    showToast("Đã lưu hồ sơ nháp", "Thông tin hồ sơ đã được lưu lại.", "info");
  };

  const handleSubmit = async (e) => {
    e.preventDefault();
    setError("");

    const cleanId = applicationId.trim();
    if (!cleanId || !/^[A-Za-z0-9_-]{1,50}$/.test(cleanId)) {
      setError("Mã hồ sơ không hợp lệ.");
      return;
    }
    if (!applicantName.trim()) {
      setError("Vui lòng nhập họ và tên người vay.");
      return;
    }
    if (files.length === 0) {
      setError("Vui lòng đính kèm ít nhất 1 tệp chứng từ trước khi gửi.");
      return;
    }

    setSubmitting(true);
    try {
      const created = await submitUpload({
        applicationId: cleanId,
        productType: PRODUCT_TYPES.UNSECURED_SALARIED_LOAN,
        applicantName: applicantName.trim(),
        loanAmount: existingDossier?.loanAmount || draftLoan.loanAmount,
        branch: existingDossier?.branch,
        files,
      });
      setUploadedResult(created);
      if (!isSupplementMode) {
        setDraftLoan((prev) => ({ ...prev, applicationId: "" }));
      }
      showToast(
        "Đã nộp hồ sơ thành công",
        `Hồ sơ ${cleanId} đã được tiếp nhận và đang kiểm tra.`,
        "success"
      );
    } catch (err) {
      const status = err?.response?.status;
      const rawMsg =
        err?.response?.data?.detail ||
        err?.response?.data?.message ||
        err?.message ||
        "";
      if (status === 403 || rawMsg.toLowerCase().includes("no verified access")) {
        const freshId = `APP-2026-${Math.floor(100 + Math.random() * 900)}`;
        if (!isSupplementMode) {
          setApplicationId(freshId);
          setDraftLoan((prev) => ({ ...prev, applicationId: freshId }));
          setError(
            `Mã hồ sơ ${cleanId} đã thuộc về một tài khoản khác nên không thể ghi đè. Hệ thống đã tự cấp mã hồ sơ mới (${freshId}) — bạn chỉ cần bấm "Gửi hồ sơ" lại nhé.`
          );
        } else {
          setError(
            `Tài khoản hiện tại không có quyền nộp bổ sung cho hồ sơ ${cleanId}. Vui lòng đăng nhập đúng tài khoản chủ hồ sơ.`
          );
        }
      } else {
        setError(
          rawMsg || "Không thể gửi hồ sơ lúc này. Vui lòng thử lại."
        );
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <AppLayout>
      <div className="flex flex-col gap-5">
        {/* Heading */}
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <nav className="flex items-center gap-1.5 text-[12px] text-slate-500 mb-1">
              <span>Hồ sơ vay</span>
              <ChevronRight className="size-3" aria-hidden="true" />
              <span className="text-slate-900 font-medium">
                {isSupplementMode ? "Nộp bổ sung chứng từ" : "Tải chứng từ"}
              </span>
            </nav>
            <h1 className="mt-1 text-[24px] font-semibold tracking-tight text-slate-900">
              {isSupplementMode
                ? `Nộp bổ sung chứng từ · ${applicationId}`
                : "Tải chứng từ hồ sơ vay"}
            </h1>
            <p className="text-[13px] text-slate-600 mt-0.5">
              Tải lên bản chụp hoặc PDF rõ nét của 4 nhóm giấy tờ bên dưới để
              hoàn tất đăng ký
            </p>
          </div>
        </div>

        <ProgressStepper currentStep={uploadedResult ? 3 : 2} />

        {/* Success Result Banner */}
        {uploadedResult && (
          <div className="rounded-xl bg-emerald-50 border border-emerald-200 p-5 flex flex-wrap items-center justify-between gap-4">
            <div className="flex items-start gap-3">
              <CheckCircle2
                className="size-6 text-emerald-700 shrink-0 mt-0.5"
                aria-hidden="true"
              />
              <div>
                <div className="text-[15px] font-semibold text-emerald-900">
                  Đã tiếp nhận hồ sơ {uploadedResult.applicationId}
                </div>
                <p className="text-[12px] text-emerald-800 mt-0.5">
                  Ngân hàng đã nhận đủ tệp bạn gửi và đang tiến hành kiểm tra
                  tính đầy đủ của chứng từ.
                </p>
              </div>
            </div>
            <button
              type="button"
              onClick={() =>
                navigate(
                  isOfficer
                    ? `/admin/review/${encodeURIComponent(
                        uploadedResult.applicationId
                      )}`
                    : "/customer/my-dossiers"
                )
              }
              className="px-4 py-2.5 rounded-xl bg-emerald-700 hover:bg-emerald-800 text-white text-[13px] font-semibold inline-flex items-center gap-2 transition-colors"
            >
              <span>
                {isOfficer ? "Mở Review Workspace AI" : "Xem hồ sơ của tôi"}
              </span>
              <ArrowRight className="size-4" aria-hidden="true" />
            </button>
          </div>
        )}

        <div className="grid grid-cols-1 xl:grid-cols-[1fr_340px] gap-6 items-start">
          {/* Left Dropzone & Files Form */}
          <form
            onSubmit={handleSubmit}
            className="bg-white border border-slate-200 rounded-2xl p-6 shadow-card flex flex-col gap-5"
          >
            {error && (
              <div
                role="alert"
                className="rounded-xl bg-rose-50 border border-rose-200 px-4 py-3 text-[12px] text-rose-700 flex items-start gap-2.5"
              >
                <AlertCircle className="size-4 shrink-0 mt-0.5" aria-hidden="true" />
                <span>{error}</span>
              </div>
            )}

            {/* Metadata fields: Officer can edit both ID & Name; Customer sees clean summary */}
            {isOfficer ? (
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                <div>
                  <label
                    htmlFor="up-app-id"
                    className="text-[12px] font-medium text-slate-700"
                  >
                    Mã hồ sơ (Application ID){" "}
                    <span className="text-sky-700">*</span>
                  </label>
                  <input
                    id="up-app-id"
                    value={applicationId}
                    onChange={(e) => setApplicationId(e.target.value)}
                    disabled={isSupplementMode}
                    className="mt-1.5 w-full h-10 rounded-xl border border-slate-300 disabled:bg-slate-50 px-3 text-[13px] font-mono text-slate-900 focus:border-sky-700 focus:outline-none"
                  />
                </div>
                <div>
                  <label
                    htmlFor="up-name"
                    className="text-[12px] font-medium text-slate-700"
                  >
                    Họ và tên khách hàng <span className="text-sky-700">*</span>
                  </label>
                  <input
                    id="up-name"
                    value={applicantName}
                    onChange={(e) => setApplicantName(e.target.value)}
                    className="mt-1.5 w-full h-10 rounded-xl border border-slate-300 px-3 text-[13px] font-medium text-slate-900 focus:border-sky-700 focus:outline-none"
                  />
                </div>
              </div>
            ) : (
              <div className="flex flex-wrap items-center justify-between gap-2 pb-3 border-b border-slate-100 text-[13px]">
                <span className="text-slate-600">
                  Người vay:{" "}
                  <strong className="text-slate-900">{applicantName}</strong>
                </span>
                <span className="text-[12px] text-slate-500 font-mono">
                  Mã hồ sơ: {applicationId}
                </span>
              </div>
            )}

            {/* Drag & Drop Zone */}
            <div
              onDragOver={(e) => {
                e.preventDefault();
                setDragActive(true);
              }}
              onDragLeave={() => setDragActive(false)}
              onDrop={handleDrop}
              onClick={() => fileInputRef.current?.click()}
              role="button"
              tabIndex={0}
              onKeyDown={(e) => {
                if (e.key === "Enter" || e.key === " ") {
                  e.preventDefault();
                  fileInputRef.current?.click();
                }
              }}
              className={`cursor-pointer rounded-xl border-2 border-dashed transition-colors py-8 px-6 text-center flex flex-col items-center gap-2 ${
                dragActive
                  ? "border-sky-700 bg-sky-100/60"
                  : "border-sky-400 bg-sky-50/40 hover:bg-sky-50"
              }`}
            >
              <input
                ref={fileInputRef}
                type="file"
                multiple
                accept=".pdf,.jpg,.jpeg,.png"
                className="sr-only"
                onChange={(e) => {
                  addValidatedFiles(e.target.files);
                  e.target.value = "";
                }}
              />
              <div className="size-12 rounded-full bg-white border border-sky-200 flex items-center justify-center text-sky-700">
                <CloudUpload className="size-6" aria-hidden="true" />
              </div>
              <div className="text-[14px] font-semibold text-slate-900">
                Kéo thả chứng từ vào đây hoặc bấm{" "}
                <span className="text-sky-700 underline">chọn tệp từ máy</span>
              </div>
              <div className="text-[12px] text-slate-600">
                Hỗ trợ PDF, PNG, JPG/JPEG · Tối đa 20 MiB mỗi tệp
              </div>
            </div>

            {/* Attached Files List */}
            <div className="flex items-center justify-between text-[13px]">
              <span className="font-semibold text-slate-900 tabular-nums">
                Tệp đã ghi nhận ({files.length + fileErrors.length} / {MAX_FILES})
              </span>
              {files.length > 0 && (
                <span className="text-[12px] text-slate-500">
                  Bấm Xem thử để kiểm tra độ rõ nét trước khi gửi
                </span>
              )}
            </div>

            {files.length === 0 ? (
              <div className="rounded-xl border border-slate-200 bg-slate-50/70 px-4 py-6 text-center text-[12px] text-slate-600">
                {fileErrors.length > 0
                  ? "Không có tệp hợp lệ. Vui lòng chọn lại các tệp được hỗ trợ."
                  : "Chưa có tệp nào được chọn. Hãy chọn các bản chụp hoặc PDF giấy tờ của bạn từ máy tính."}
              </div>
            ) : (
              <div className="flex flex-col gap-2.5">
                {files.map((file, idx) => {
                  const guessed = guessDocTypeFromName(file.name);
                  return (
                    <div
                      key={`${file.name}-${idx}`}
                      className="rounded-xl bg-slate-50 border border-slate-200 px-4 py-3 flex flex-wrap items-center justify-between gap-3"
                    >
                      <div className="flex items-center gap-3 min-w-0">
                        <div className="size-9 rounded-lg bg-sky-100 text-sky-800 flex items-center justify-center shrink-0">
                          <FileText className="size-4" aria-hidden="true" />
                        </div>
                        <div className="min-w-0">
                          <div className="flex flex-wrap items-center gap-2">
                            <span className="text-[13px] font-semibold text-slate-900 truncate max-w-[260px]">
                              {file.name}
                            </span>
                            <span className="px-2 py-0.5 rounded-md bg-sky-50 border border-sky-200 text-[11px] font-medium text-sky-800">
                              {guessed.label}
                            </span>
                          </div>
                          <div className="text-[12px] text-slate-500 mt-0.5 tabular-nums">
                            {formatBytes(file.size)}
                          </div>
                        </div>
                      </div>
                      <div className="flex items-center gap-3">
                        <button
                          type="button"
                          onClick={() => setPreviewTarget(file)}
                          className="text-[12px] font-semibold text-sky-700 hover:underline inline-flex items-center gap-1"
                        >
                          <Eye className="size-3.5" aria-hidden="true" />
                          Xem thử
                        </button>
                        <button
                          type="button"
                          onClick={() => handleRemoveFile(idx)}
                          aria-label={`Xóa tệp ${file.name}`}
                          className="text-slate-500 hover:text-rose-600 p-1 rounded transition-colors"
                        >
                          <X className="size-4" aria-hidden="true" />
                        </button>
                      </div>
                    </div>
                  );
                })}
              </div>
            )}

            {/* Rejected Files Inventory */}
            {fileErrors.length > 0 && (
              <section
                aria-labelledby="file-errors-title"
                className="rounded-xl border border-rose-200 bg-rose-50/70 p-4"
              >
                <div className="flex items-center justify-between gap-3 mb-3">
                  <div className="flex items-center gap-2">
                    <AlertCircle
                      className="size-5 text-rose-700 shrink-0"
                      aria-hidden="true"
                    />
                    <h3
                      id="file-errors-title"
                      className="text-[14px] font-semibold text-rose-900"
                    >
                       Danh sách tệp bị chặn
                    </h3>
                  </div>

                   <span className="text-[12px] font-semibold text-rose-800 tabular-nums">
                      {fileErrors.length} tệp lỗi
                    </span>
                </div>

                <p className="text-[12px] text-rose-800 mb-3">
                  Các tệp dưới đây vẫn được tính trong tổng số tệp đầu vào
                  và cần được giải trình.
                </p>

                <div className="flex flex-col gap-2">
                  {fileErrors.map((file, index) => (
                    <div
                      key={`${file.fileName}-${index}`}
                      className="flex items-start justify-between gap-3 rounded-lg border border-rose-200 bg-white p-3"
                    >
                      <div className="flex items-start gap-2 min-w-0">
                        <AlertCircle
                          className="size-4 text-rose-600 shrink-0 mt-0.5"
                          aria-hidden="true"
                        />

                        <div className="min-w-0">
                          <p className="text-[13px] font-semibold text-slate-900 break-all">
                            {file.fileName}
                          </p>

                          <p className="text-[12px] text-rose-700 mt-1">
                            {file.reason}
                          </p>

                          <span className="text-[11px] text-slate-500">
                            Mã lỗi: {file.code}
                          </span>
                        </div>
                      </div>

                      <span className="shrink-0 text-[11px] font-semibold text-rose-700">
                        Bị chặn
                      </span>
                    </div>
                  ))}
                </div>
              </section>
            )}


            <div className="flex flex-wrap items-center justify-between gap-3 pt-3 border-t border-slate-100">
              <button
                type="button"
                onClick={handleSaveDraft}
                className="px-4 py-2.5 rounded-xl border border-slate-300 bg-white hover:bg-slate-50 text-[13px] font-semibold text-slate-700 transition-colors"
              >
                Lưu nháp
              </button>
              <button
                type="submit"
                disabled={submitting}
                className="px-5 py-2.5 rounded-xl bg-sky-700 hover:bg-sky-800 disabled:opacity-60 text-white text-[13px] font-semibold shadow-sm inline-flex items-center gap-2 transition-colors"
              >
                <span>
                  {submitting
                    ? "Đang tải lên và kiểm tra hồ sơ..."
                    : "Gửi hồ sơ"}
                </span>
                <ArrowRight className="size-4" aria-hidden="true" />
              </button>
            </div>
          </form>

          {/* Right Dynamic 4-Slot Checklist */}
          <div className="bg-white border border-slate-200 rounded-xl p-5 shadow-card flex flex-col gap-3.5">
            <div className="flex items-center justify-between">
              <span className="text-[14px] font-semibold text-slate-900">
                Danh mục giấy tờ cần nộp
              </span>
              <span
                className={`text-[12px] font-semibold tabular-nums ${
                  coverageCount === 4 ? "text-emerald-700" : "text-amber-700"
                }`}
              >
                {coverageCount}/4 nhóm
              </span>
            </div>
            <div className="h-2 w-full rounded-full bg-slate-100 overflow-hidden">
              <div
                className={`h-full rounded-full transition-[width] duration-300 ${
                  coverageCount === 4 ? "bg-emerald-600" : "bg-sky-700"
                }`}
                style={{ width: `${coveragePct}%` }}
              />
            </div>
            <div className="flex flex-col gap-2">
              {REQUIRED_SLOTS.map((slot) => {
                const matched = detectedByType.get(slot.type);
                return (
                  <div
                    key={slot.type}
                    className={`rounded-lg border px-3 py-2.5 flex items-start gap-2.5 ${
                      matched
                        ? "bg-emerald-50/70 border-emerald-200"
                        : "bg-slate-50 border-slate-200"
                    }`}
                  >
                    <span
                      className={`size-5 rounded-full flex items-center justify-center text-[11px] font-bold shrink-0 mt-0.5 ${
                        matched
                          ? "bg-emerald-600 text-white"
                          : "bg-slate-300 text-slate-700"
                      }`}
                    >
                      {matched ? (
                        <Check className="size-3" aria-hidden="true" />
                      ) : (
                        "·"
                      )}
                    </span>
                    <div className="min-w-0">
                      <div className="text-[12px] font-semibold text-slate-900">
                        {slot.title}
                      </div>
                      <div
                        className={`text-[12px] truncate ${
                          matched ? "text-emerald-800" : "text-slate-600"
                        }`}
                      >
                        {matched ? matched.name : "Chưa đính kèm"}
                      </div>
                    </div>
                  </div>
                );
              })}
            </div>
          </div>
        </div>
      </div>

      {/* Quick File Preview Modal */}
      {previewTarget && (
        <div
          role="dialog"
          aria-modal="true"
          aria-label="Xem nhanh chứng từ"
          className="fixed inset-0 z-50 bg-slate-900/55 backdrop-blur-sm flex items-center justify-center p-4"
          onClick={() => setPreviewTarget(null)}
        >
          <div
            className="toast-in bg-white rounded-2xl max-w-2xl w-full p-6 shadow-elevated border border-slate-200 flex flex-col gap-4"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-center justify-between border-b border-slate-100 pb-3">
              <div className="min-w-0">
                <div className="text-[15px] font-semibold text-slate-900 truncate">
                  {previewTarget.name}
                </div>
                <div className="text-[12px] text-slate-500 tabular-nums">
                  {formatBytes(previewTarget.size)} ·{" "}
                  {guessDocTypeFromName(previewTarget.name).label}
                </div>
              </div>
              <button
                type="button"
                onClick={() => setPreviewTarget(null)}
                aria-label="Đóng xem trước"
                className="p-1.5 rounded-lg hover:bg-slate-100 text-slate-500"
              >
                <X className="size-4" aria-hidden="true" />
              </button>
            </div>

            <div className="rounded-xl bg-slate-100 border border-slate-200 overflow-hidden h-[420px] flex items-center justify-center">
              {previewTarget.type?.startsWith("image/") ? (
                <img
                  src={previewUrl}
                  alt={previewTarget.name}
                  className="max-h-full max-w-full object-contain"
                />
              ) : (
                <iframe
                  title={previewTarget.name}
                  src={previewUrl}
                  className="w-full h-full bg-white"
                />
              )}
            </div>

            <div className="flex justify-end">
              <button
                type="button"
                onClick={() => setPreviewTarget(null)}
                className="px-4 py-2 rounded-xl bg-sky-700 hover:bg-sky-800 text-white text-[12px] font-semibold"
              >
                Đóng
              </button>
            </div>
          </div>
        </div>
      )}
    </AppLayout>
  );
}

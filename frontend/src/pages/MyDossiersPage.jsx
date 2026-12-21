import IntakeNotice from "../components/IntakeNotice";
import { useEffect, useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";
import {
  AlertTriangle,
  ChevronLeft,
  ChevronRight,
  X,
} from "lucide-react";
import AppLayout from "../components/AppLayout";
import DocumentMatrix from "../components/DocumentMatrix";
import {
  CompletenessStatusBadge,
  DocStatusBadge,
} from "../components/StatusBadge";
import { DOC_TYPE_META, normalizeDocType } from "../constants/statusCodes";
import { useAuth } from "../context/AuthContext";
import { useDossiers } from "../context/DossierContext";

function formatDateVi(dateStr) {
  if (!dateStr) return "—";
  const parts = String(dateStr).split("T")[0].split("-");
  if (parts.length === 3) return `${parts[2]}/${parts[1]}/${parts[0]}`;
  return dateStr;
}

const PAGE_SIZE = 5;

export default function MyDossiersPage() {
  const { user } = useAuth();
  const { dossiers, isLoading } = useDossiers();
  const navigate = useNavigate();

  const [statusFilter, setStatusFilter] = useState("ALL");
  const [page, setPage] = useState(1);
  const [selectedDetail, setSelectedDetail] = useState(null);

  useEffect(() => {
    if (!selectedDetail) return;
    const onKey = (e) => {
      if (e.key === "Escape") setSelectedDetail(null);
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [selectedDetail]);

  const myDossiers = useMemo(() => {
    const targetName = (user?.fullName || "").trim().toLowerCase();
    if (!targetName) return [];
    return dossiers.filter(
      (d) => d.applicantName?.trim().toLowerCase() === targetName
    );
  }, [dossiers, user]);

  const incompleteCount = useMemo(
    () =>
      myDossiers.filter((d) => d.completenessStatus === "INCOMPLETE").length,
    [myDossiers]
  );

  const filtered = useMemo(() => {
    return myDossiers.filter(
      (d) => statusFilter === "ALL" || d.completenessStatus === statusFilter
    );
  }, [myDossiers, statusFilter]);

  const totalPages = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE));
  const safePage = Math.min(page, totalPages);
  const visibleRows = filtered.slice(
    (safePage - 1) * PAGE_SIZE,
    safePage * PAGE_SIZE
  );

  const filterTabs = [
    { key: "ALL", label: `Tất cả (${myDossiers.length})` },
    { key: "INCOMPLETE", label: "Cần bổ sung" },
    { key: "REVIEW_NEEDED", label: "Đang thẩm định" },
    { key: "READY_FOR_CREDIT_REVIEW", label: "Đã đủ hồ sơ" },
  ];

  return (
    <AppLayout>
      <div className="flex flex-col gap-6">
        {/* Heading */}
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <nav className="flex items-center gap-1.5 text-[12px] text-slate-500 mb-1">
              <span>Khách hàng vay</span>
              <ChevronRight className="size-3" aria-hidden="true" />
              <span className="text-slate-900 font-medium">
                Hồ sơ vay của tôi
              </span>
            </nav>
            <h1 className="text-[24px] font-semibold tracking-tight text-slate-900">
              Hồ sơ vay của tôi
            </h1>
            <p className="text-[13px] text-slate-600 mt-0.5">
              Theo dõi tình trạng xét duyệt các khoản vay đã đăng ký và nộp bổ
              sung giấy tờ khi cần
            </p>
          </div>
          <button
            type="button"
            onClick={() => navigate("/customer/select-package")}
            className="px-4 py-2.5 rounded-xl bg-sky-700 hover:bg-sky-800 text-white text-[13px] font-semibold shadow-sm transition-colors"
          >
            + Đăng ký khoản vay mới
          </button>
        </div>

        {/* Incomplete Alert Banner */}
        {incompleteCount > 0 && (
          <div className="rounded-xl bg-rose-50 border border-rose-200 px-5 py-4 flex flex-wrap items-center justify-between gap-3">
            <div className="flex items-start gap-3">
              <div className="size-9 rounded-lg bg-rose-100 text-rose-700 flex items-center justify-center shrink-0 mt-0.5">
                <AlertTriangle className="size-4" aria-hidden="true" />
              </div>
              <div>
                <div className="text-[14px] font-semibold text-rose-900">
                  Bạn có {incompleteCount} hồ sơ cần bổ sung chứng từ
                </div>
                <div className="text-[12px] text-rose-800 mt-0.5">
                  Vui lòng tải lên giấy tờ còn thiếu để ngân hàng tiếp tục xét
                  duyệt khoản vay của bạn.
                </div>
              </div>
            </div>
            <button
              type="button"
              onClick={() => {
                const firstInc = myDossiers.find(
                  (d) => d.completenessStatus === "INCOMPLETE"
                );
                navigate(
                  firstInc
                    ? `/customer/upload?applicationId=${encodeURIComponent(
                        firstInc.applicationId
                      )}&mode=supplement`
                    : "/customer/upload"
                );
              }}
              className="px-4 py-2 rounded-xl bg-rose-700 hover:bg-rose-800 text-white text-[12px] font-semibold transition-colors"
            >
              Nộp bổ sung ngay →
            </button>
          </div>
        )}

        {/* Table Card */}
        <div className="bg-white border border-slate-200 rounded-2xl shadow-card overflow-hidden">
          {myDossiers.length > 1 && (
            <div className="px-6 py-3.5 border-b border-slate-200 flex flex-wrap items-center justify-between gap-3">
              <div className="flex flex-wrap items-center gap-1.5">
                {filterTabs.map((tab) => {
                  const active = statusFilter === tab.key;
                  return (
                    <button
                      key={tab.key}
                      type="button"
                      onClick={() => {
                        setStatusFilter(tab.key);
                        setPage(1);
                      }}
                      className={`px-3 py-1.5 rounded-lg text-[12px] font-medium transition-colors ${
                        active
                          ? "bg-slate-900 text-white"
                          : "bg-slate-100 text-slate-700 hover:bg-slate-200/80"
                      }`}
                    >
                      {tab.label}
                    </button>
                  );
                })}
              </div>
              <div className="flex items-center gap-3 text-[12px] text-slate-600">
                <span className="inline-flex items-center gap-1.5">
                  <span className="size-2.5 rounded-sm bg-emerald-500" />
                  Đạt
                </span>
                <span className="inline-flex items-center gap-1.5">
                  <span className="size-2.5 rounded-sm bg-amber-400" />
                  Đang kiểm tra
                </span>
                <span className="inline-flex items-center gap-1.5">
                  <span className="size-2.5 rounded-sm bg-rose-500" />
                  Cần bổ sung
                </span>
              </div>
            </div>
          )}

          <div className="overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="bg-slate-50 border-b border-slate-200 text-[12px] font-medium text-slate-600">
                  <th className="py-3.5 pl-6 pr-3">Mã hồ sơ</th>
                  <th className="py-3.5 px-3">Khoản vay</th>
                  <th className="py-3.5 px-3">Tình trạng 4 nhóm chứng từ</th>
                  <th className="py-3.5 px-3">Ngày nộp</th>
                  <th className="py-3.5 px-3">Trạng thái</th>
                  <th className="py-3.5 pl-3 pr-6 text-right">Hành động</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 text-[13px]">
                {isLoading ? (
                  [1, 2, 3].map((n) => (
                    <tr key={n}>
                      <td className="py-4 pl-6 pr-3">
                        <div className="skeleton h-4 w-28 rounded-md" />
                      </td>
                      <td className="py-4 px-3">
                        <div className="skeleton h-4 w-28 rounded-md" />
                      </td>
                      <td className="py-4 px-3">
                        <div className="skeleton h-4 w-48 rounded-md" />
                      </td>
                      <td className="py-4 px-3">
                        <div className="skeleton h-4 w-20 rounded-md" />
                      </td>
                      <td className="py-4 px-3">
                        <div className="skeleton h-6 w-28 rounded-full" />
                      </td>
                      <td className="py-4 pl-3 pr-6">
                        <div className="skeleton h-8 w-24 rounded-lg ml-auto" />
                      </td>
                    </tr>
                  ))
                ) : visibleRows.length === 0 ? (
                  <tr>
                    <td colSpan={6} className="py-12 text-center">
                      <div className="text-[14px] font-semibold text-slate-800">
                        {myDossiers.length === 0
                          ? "Bạn chưa có hồ sơ vay nào"
                          : "Không có hồ sơ nào trong mục này"}
                      </div>
                      <div className="text-[12px] text-slate-500 mt-1">
                        {myDossiers.length === 0
                          ? "Bắt đầu đăng ký gói vay tiêu dùng để nhận ước tính trả góp ngay."
                          : "Chọn mục Tất cả để xem toàn bộ hồ sơ của bạn."}
                      </div>
                      {myDossiers.length === 0 ? (
                        <button
                          type="button"
                          onClick={() => navigate("/customer/select-package")}
                          className="mt-3 px-4 py-2 rounded-xl bg-sky-700 hover:bg-sky-800 text-white text-[12px] font-semibold"
                        >
                          Đăng ký khoản vay ngay
                        </button>
                      ) : (
                        <button
                          type="button"
                          onClick={() => setStatusFilter("ALL")}
                          className="mt-3 px-3.5 py-1.5 rounded-lg bg-sky-50 hover:bg-sky-100 text-sky-800 text-[12px] font-semibold"
                        >
                          Xem tất cả
                        </button>
                      )}
                    </td>
                  </tr>
                ) : (
                  visibleRows.map((d) => (
                    <tr
                      key={d.applicationId}
                      className="hover:bg-slate-50/80 transition-colors"
                    >
                      <td className="py-4 pl-6 pr-3 font-mono font-semibold text-sky-700">
                        <button
                          type="button"
                          onClick={() => setSelectedDetail(d)}
                          className="hover:underline"
                        >
                          {d.applicationId}
                        </button>
                      </td>
                      <td className="py-4 px-3">
                        <div className="font-semibold text-slate-900 tabular-nums">
                          {d.loanAmount || "100.000.000 VNĐ"}
                        </div>
                        <div className="text-[12px] text-slate-500 tabular-nums">
                          Lần nộp {d.version || 1}
                        </div>
                      </td>
                      <td className="py-4 px-3">
                        <DocumentMatrix dossier={d} />
                      </td>
                      <td className="py-4 px-3 text-slate-600 tabular-nums">
                        {formatDateVi(
                          d.submittedAt ||
                            d.versionCreatedAt ||
                            d.evaluatedAt ||
                            d.updatedAt ||
                            d.createdAt
                        )}
                      </td>
                      <td className="py-4 px-3">
                        <CompletenessStatusBadge
                          status={d.completenessStatus}
                          role="CUSTOMER"
                        />
                      </td>
                      <td className="py-4 pl-3 pr-6 text-right">
                        {d.completenessStatus === "READY_FOR_CREDIT_REVIEW" ? (
                          <button
                            type="button"
                            onClick={() => setSelectedDetail(d)}
                            className="px-3.5 py-1.5 rounded-lg text-[12px] font-semibold bg-slate-100 hover:bg-slate-200 text-slate-700 transition-colors"
                          >
                            Xem chi tiết
                          </button>
                        ) : (
                          <button
                            type="button"
                            onClick={() =>
                              navigate(
                                `/customer/upload?applicationId=${encodeURIComponent(
                                  d.applicationId
                                )}&mode=supplement`
                              )
                            }
                            className="px-3.5 py-1.5 rounded-lg text-[12px] font-semibold bg-sky-700 hover:bg-sky-800 text-white transition-colors"
                          >
                            Nộp bổ sung
                          </button>
                        )}
                      </td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>

          {/* Pagination Footer */}
          {filtered.length > PAGE_SIZE && (
            <div className="px-6 py-3.5 bg-slate-50 border-t border-slate-200 flex items-center justify-between text-[12px] text-slate-600">
              <span className="tabular-nums">
                Hiển thị {(safePage - 1) * PAGE_SIZE + 1}–
                {Math.min(safePage * PAGE_SIZE, filtered.length)} trên{" "}
                {filtered.length} hồ sơ
              </span>
              <div className="flex items-center gap-1.5">
                <button
                  type="button"
                  disabled={safePage <= 1}
                  onClick={() => setPage((p) => Math.max(1, p - 1))}
                  className="p-1.5 rounded-lg border border-slate-200 bg-white disabled:opacity-40 hover:bg-slate-100"
                  aria-label="Trang trước"
                >
                  <ChevronLeft className="size-4" aria-hidden="true" />
                </button>
                <span className="px-2.5 font-mono font-semibold text-slate-700 tabular-nums">
                  {safePage} / {totalPages}
                </span>
                <button
                  type="button"
                  disabled={safePage >= totalPages}
                  onClick={() => setPage((p) => Math.min(totalPages, p + 1))}
                  className="p-1.5 rounded-lg border border-slate-200 bg-white disabled:opacity-40 hover:bg-slate-100"
                  aria-label="Trang sau"
                >
                  <ChevronRight className="size-4" aria-hidden="true" />
                </button>
              </div>
            </div>
          )}
        </div>
      </div>

      {/* Customer Detail Modal (Clean — no raw SHA-256 hashes) */}
      {selectedDetail && (
        <div
          role="dialog"
          aria-modal="true"
          aria-label="Chi tiết hồ sơ vay"
          className="fixed inset-0 z-50 bg-slate-900/55 backdrop-blur-sm flex items-center justify-center p-4"
          onClick={() => setSelectedDetail(null)}
        >
          <div
            className="toast-in bg-white rounded-2xl max-w-[580px] w-full shadow-elevated border border-slate-200 overflow-hidden"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="px-6 py-4 border-b border-slate-200 flex items-center justify-between">
              <div>
                <div className="text-[16px] font-semibold text-slate-900">
                  Hồ sơ {selectedDetail.applicationId}
                </div>
                <div className="text-[12px] text-slate-600 mt-0.5">
                  Vay tín chấp theo lương ·{" "}
                  {selectedDetail.loanAmount || "100.000.000 VNĐ"}
                </div>
              </div>
              <button
                type="button"
                onClick={() => setSelectedDetail(null)}
                aria-label="Đóng"
                className="p-1.5 rounded-lg hover:bg-slate-100 text-slate-500"
              >
                <X className="size-4" aria-hidden="true" />
              </button>
            </div>
            <div className="p-6 flex flex-col gap-3 max-h-[65vh] overflow-y-auto">
              <IntakeNotice dossier={selectedDetail} />
              {(selectedDetail.documents || []).length === 0 ? (
                <div className="text-center py-6 text-[13px] text-slate-500">
                  Chưa có tệp chứng từ nào được ghi nhận cho hồ sơ này.
                </div>
              ) : (
                (selectedDetail.documents || []).map((doc, idx) => {
                  const meta =
                    DOC_TYPE_META[normalizeDocType(doc.docType)] || {};
                  const isOk =
                    String(doc.aiStatus || doc.status || "").toUpperCase() ===
                    "VALID";
                  return (
                    <div
                      key={doc.fileId || idx}
                      className={`rounded-xl border p-3.5 flex flex-col gap-1.5 ${
                        isOk
                          ? "border-emerald-200 bg-emerald-50/30"
                          : "border-rose-200 bg-rose-50/40"
                      }`}
                    >
                      <div className="flex items-center justify-between gap-2">
                        <span className="text-[13px] font-semibold text-slate-900 truncate">
                          {meta.label || "Chứng từ đính kèm"} ·{" "}
                          <span className="font-normal text-slate-600">
                            {doc.fileName}
                          </span>
                        </span>
                        <DocStatusBadge status={doc.aiStatus || doc.status} />
                      </div>
                      {doc.reason && (
                        <p
                          className={`text-[12px] ${
                            isOk ? "text-slate-600" : "text-rose-700 font-medium"
                          }`}
                        >
                          {doc.reason}
                        </p>
                      )}
                    </div>
                  );
                })
              )}
            </div>
            <div className="px-6 py-4 bg-slate-50 border-t border-slate-200 flex justify-end gap-2.5">
              <button
                type="button"
                onClick={() => setSelectedDetail(null)}
                className="px-4 py-2 rounded-xl border border-slate-300 bg-white text-[12px] font-semibold text-slate-700"
              >
                Đóng
              </button>
              {selectedDetail.completenessStatus !==
                "READY_FOR_CREDIT_REVIEW" && (
                <button
                  type="button"
                  onClick={() => {
                    const id = selectedDetail.applicationId;
                    setSelectedDetail(null);
                    navigate(
                      `/customer/upload?applicationId=${encodeURIComponent(
                        id
                      )}&mode=supplement`
                    );
                  }}
                  className="px-4 py-2 rounded-xl bg-sky-700 hover:bg-sky-800 text-white text-[12px] font-semibold"
                >
                  Nộp bổ sung chứng từ →
                </button>
              )}
            </div>
          </div>
        </div>
      )}
    </AppLayout>
  );
}

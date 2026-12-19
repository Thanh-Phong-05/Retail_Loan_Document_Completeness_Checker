import { useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";
import {
  ChevronLeft,
  ChevronRight,
  Search,
  Database,
} from "lucide-react";
import AppLayout from "../components/AppLayout";
import DocumentMatrix from "../components/DocumentMatrix";
import { CompletenessStatusBadge } from "../components/StatusBadge";
import { useDossiers } from "../context/DossierContext";

function formatDateVi(dateStr) {
  if (!dateStr) return "—";
  const parts = String(dateStr).split("T")[0].split("-");
  if (parts.length === 3) return `${parts[2]}/${parts[1]}/${parts[0]}`;
  return dateStr;
}

const PAGE_SIZE = 6;

export default function DashboardPage({ queueOnly = false }) {
  const { dossiers, isLoading, useMockApi } = useDossiers();
  const navigate = useNavigate();

  const [search, setSearch] = useState("");
  const [statusFilter, setStatusFilter] = useState(
    queueOnly ? "REVIEW_NEEDED" : "ALL"
  );
  const [page, setPage] = useState(1);

  const counts = useMemo(
    () => ({
      ALL: dossiers.length,
      READY_FOR_CREDIT_REVIEW: dossiers.filter(
        (d) => d.completenessStatus === "READY_FOR_CREDIT_REVIEW"
      ).length,
      REVIEW_NEEDED: dossiers.filter(
        (d) => d.completenessStatus === "REVIEW_NEEDED"
      ).length,
      INCOMPLETE: dossiers.filter(
        (d) => d.completenessStatus === "INCOMPLETE"
      ).length,
      STALE: dossiers.filter((d) => d.completenessStatus === "STALE").length,
    }),
    [dossiers]
  );

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    return dossiers.filter((d) => {
      const matchStatus =
        statusFilter === "ALL" || d.completenessStatus === statusFilter;
      const matchQuery =
        !q ||
        (d.applicationId || "").toLowerCase().includes(q) ||
        (d.applicantName || "").toLowerCase().includes(q);
      return matchStatus && matchQuery;
    });
  }, [dossiers, search, statusFilter]);

  const totalPages = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE));
  const safePage = Math.min(page, totalPages);
  const visibleRows = filtered.slice(
    (safePage - 1) * PAGE_SIZE,
    safePage * PAGE_SIZE
  );

  const fmtNum = (n) => String(n);

  const kpis = [
    {
      key: "ALL",
      label: "Tổng số hồ sơ",
      val: counts.ALL,
      sub: "100% danh mục",
      pct: 100,
      text: "text-slate-900",
      bar: "bg-slate-800",
    },
    {
      key: "READY_FOR_CREDIT_REVIEW",
      label: "Sẵn sàng phê duyệt",
      val: counts.READY_FOR_CREDIT_REVIEW,
      sub: `${Math.round(
        (counts.READY_FOR_CREDIT_REVIEW / Math.max(1, counts.ALL)) * 100
      )}% đạt chuẩn`,
      pct: Math.round(
        (counts.READY_FOR_CREDIT_REVIEW / Math.max(1, counts.ALL)) * 100
      ),
      text: "text-emerald-700",
      bar: "bg-emerald-500",
    },
    {
      key: "REVIEW_NEEDED",
      label: "Cần rà soát AI",
      val: counts.REVIEW_NEEDED,
      sub: "Ưu tiên SLA hôm nay",
      pct: Math.round(
        (counts.REVIEW_NEEDED / Math.max(1, counts.ALL)) * 100
      ),
      text: "text-amber-700",
      bar: "bg-amber-500",
    },
    {
      key: "INCOMPLETE",
      label: "Thiếu chứng từ",
      val: counts.INCOMPLETE,
      sub: "Cần bổ sung ngay",
      pct: Math.round((counts.INCOMPLETE / Math.max(1, counts.ALL)) * 100),
      text: "text-rose-700",
      bar: "bg-rose-500",
    },
    {
      key: "STALE",
      label: "Mất hiệu lực (STALE)",
      val: counts.STALE,
      sub: "Cần mở lại rà soát",
      pct: Math.round((counts.STALE / Math.max(1, counts.ALL)) * 100),
      text: "text-purple-700",
      bar: "bg-purple-600",
    },
  ];

  const showSkeleton = isLoading;

  return (
    <AppLayout>
      <div className="flex flex-col gap-6">
        {/* Heading */}
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <nav className="flex items-center gap-1.5 text-[12px] text-slate-500 mb-1">
              <span>Thẩm định tín dụng</span>
              <ChevronRight className="size-3" aria-hidden="true" />
              <span className="text-slate-900 font-medium">
                {queueOnly ? "Hàng đợi xác minh" : "Danh sách hồ sơ"}
              </span>
            </nav>
            <h1 className="text-[24px] font-semibold tracking-tight text-slate-900">
              {queueOnly
                ? "Hàng đợi xác minh hồ sơ"
                : "Danh sách hồ sơ vay tiêu dùng"}
            </h1>
            <p className="text-[13px] text-slate-600 mt-0.5">
              Bấm vào thẻ thống kê để lọc nhanh danh sách · Ma trận 4 vạch hiển
              thị tình trạng từng nhóm chứng từ
            </p>
            {useMockApi ? (
              <div
                role="status"
                aria-live="polite"
                className="mt-2 inline-flex items-center gap-2 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-[12px] font-medium text-amber-800"
              >
                <Database
                  className="size-4 shrink-0"
                  aria-hidden="true"
                />
                <span>
                  Chế độ dữ liệu mô phỏng (Mock)
                </span>
              </div>
            ) : (
              <div
                role="status"
                className="mt-2 inline-flex items-center gap-2 rounded-lg border border-emerald-200 bg-emerald-50 px-3 py-2 text-[12px] font-medium text-emerald-800"
              >
                <Database
                  className="size-4 shrink-0"
                  aria-hidden="true"
                />
                <span>
                  Chế độ dữ liệu trực tiếp (Live Backend)
                </span>
              </div>
            )}

            <div
              role="status"
              aria-live="polite"
              className="mt-2 inline-flex items-center gap-2 rounded-lg border border-slate-200 bg-slate-50 px-3 py-2 text-[12px] font-medium text-slate-700"
            >
              <Database className="size-4 shrink-0" aria-hidden="true" />
              <span>Thông báo: Chế độ bản chụp dữ liệu (Snapshot)</span>
            </div>

          </div>
          <button
            type="button"
            onClick={() => navigate("/admin/upload")}
            className="px-4 py-2.5 rounded-xl bg-sky-700 hover:bg-sky-800 text-white text-[13px] font-semibold shadow-sm transition-colors"
          >
            + Tiếp nhận hồ sơ mới
          </button>
        </div>

        {/* 4 Interactive Stat Cards (Clean unslop numbers — no decorative mini bars) */}
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
          {kpis.map((k) => {
            const active = statusFilter === k.key;
            return (
              <button
                key={k.key}
                type="button"
                onClick={() => {
                  setStatusFilter(k.key);
                  setPage(1);
                }}
                className={`text-left bg-white rounded-xl p-5 shadow-card border transition-colors ${
                  active
                    ? "border-sky-700 bg-sky-50/40"
                    : "border-slate-200 hover:border-slate-300"
                }`}
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="text-[13px] font-medium text-slate-600">
                    {k.label}
                  </span>
                  <span className={`text-[12px] font-medium tabular-nums ${k.text}`}>
                    {k.sub}
                  </span>
                </div>
                <div
                  className={`text-[30px] font-semibold mt-3 leading-none tabular-nums ${k.text}`}
                >
                  {fmtNum(k.val)}
                </div>
                <div
                  className={`text-[11px] mt-3 ${
                    active ? "text-sky-700 font-medium" : "text-slate-500"
                  }`}
                >
                  {active ? "Đang lọc theo mục này" : "Bấm để lọc danh sách"}
                </div>
              </button>
            );
          })}
        </div>

        {/* Table Card */}
        <div className="bg-white border border-slate-200 rounded-2xl shadow-card overflow-hidden">
          <div className="px-6 py-4 border-b border-slate-200 flex flex-wrap items-center justify-between gap-3">
            <div className="flex items-center gap-2.5 bg-slate-50 border border-slate-200 rounded-xl px-3.5 h-10 w-full sm:w-96 focus-within:border-sky-500">
              <Search className="size-4 text-slate-400 shrink-0" aria-hidden="true" />
              <input
                value={search}
                onChange={(e) => {
                  setSearch(e.target.value);
                  setPage(1);
                }}
                placeholder="Tìm mã hồ sơ hoặc tên người vay"
                className="w-full text-[13px] bg-transparent focus:outline-none"
              />
            </div>
            <div className="flex items-center gap-3 text-[12px] text-slate-600">
              <span className="inline-flex items-center gap-1.5">
                <span className="size-2.5 rounded-sm bg-emerald-500" />
                Đạt
              </span>
              <span className="inline-flex items-center gap-1.5">
                <span className="size-2.5 rounded-sm bg-amber-400" />
                Mờ/Thiếu ký
              </span>
              <span className="inline-flex items-center gap-1.5">
                <span className="size-2.5 rounded-sm bg-rose-500" />
                Thiếu/Lỗi
              </span>
            </div>
          </div>

          <div className="overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="bg-slate-50 border-b border-slate-200 text-[12px] font-medium text-slate-600">
                  <th className="py-3.5 pl-6 pr-3">Mã hồ sơ</th>
                  <th className="py-3.5 px-3">Người vay</th>
                  <th className="py-3.5 px-3">
                    Ma trận 4 chứng từ &amp; Tóm tắt lỗi
                  </th>
                  <th className="py-3.5 px-3">Ngày nộp</th>
                  <th className="py-3.5 px-3">Trạng thái</th>
                  <th className="py-3.5 pl-3 pr-6 text-right">Hành động</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 text-[13px]">
                {showSkeleton ? (
                  [1, 2, 3, 4].map((n) => (
                    <tr key={n}>
                      <td className="py-4 pl-6 pr-3">
                        <div className="skeleton h-4 w-28 rounded-md" />
                      </td>
                      <td className="py-4 px-3">
                        <div className="skeleton h-4 w-36 rounded-md" />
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
                      <div className="text-[14px] font-semibold text-slate-700">
                        Không tìm thấy hồ sơ nào phù hợp
                      </div>
                      <div className="text-[12px] text-slate-400 mt-1">
                        Thử thay đổi từ khóa tìm kiếm hoặc xóa bộ lọc trạng
                        thái.
                      </div>
                      <button
                        type="button"
                        onClick={() => {
                          setStatusFilter("ALL");
                          setSearch("");
                          setPage(1);
                        }}
                        className="mt-3 px-3.5 py-1.5 rounded-lg bg-sky-50 hover:bg-sky-100 text-sky-700 text-[12px] font-semibold"
                      >
                        Xóa bộ lọc
                      </button>
                    </td>
                  </tr>
                ) : (
                  visibleRows.map((d) => {
                    const isReady =
                      d.completenessStatus === "READY_FOR_CREDIT_REVIEW";
                    return (
                      <tr
                        key={d.applicationId}
                        className="hover:bg-slate-50/80 transition-colors"
                      >
                        <td className="py-4 pl-6 pr-3 font-mono font-semibold text-sky-600">
                          <button
                            type="button"
                            onClick={() =>
                              navigate(
                                `/admin/review/${encodeURIComponent(
                                  d.applicationId
                                )}`
                              )
                            }
                            className="hover:underline"
                          >
                            {d.applicationId}
                          </button>
                        </td>
                        <td className="py-4 px-3">
                          <div className="font-semibold text-slate-900">
                            {d.applicantName}
                          </div>
                          <div className="text-[11px] text-slate-500 tabular-nums">
                            v{d.version || 1} ·{" "}
                            {d.loanAmount || "100.000.000 VNĐ"}
                          </div>
                        </td>
                        <td className="py-4 px-3">
                          <DocumentMatrix dossier={d} />
                        </td>
                        <td className="py-4 px-3 text-slate-500 tabular-nums">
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
                            role="OFFICER"
                          />
                        </td>
                        <td className="py-4 pl-3 pr-6 text-right">
                          <button
                            type="button"
                            onClick={() =>
                              navigate(
                                `/admin/review/${encodeURIComponent(
                                  d.applicationId
                                )}`
                              )
                            }
                            className={`px-3.5 py-1.5 rounded-lg text-[12px] font-semibold transition-colors ${
                              isReady
                                ? "bg-slate-100 hover:bg-slate-200 text-slate-700"
                                : "bg-sky-600 hover:bg-sky-700 text-white"
                            }`}
                          >
                            {isReady ? "Xem chi tiết" : "Rà soát AI →"}
                          </button>
                        </td>
                      </tr>
                    );
                  })
                )}
              </tbody>
            </table>
          </div>

          {/* Pagination Footer */}
          {filtered.length > PAGE_SIZE && (
            <div className="px-6 py-3.5 bg-slate-50 border-t border-slate-200 flex items-center justify-between text-[12px] text-slate-500">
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
    </AppLayout>
  );
}

import { useEffect, useMemo, useState } from "react";
import {
  CheckCheck,
  CheckCircle2,
  Eye,
  FileSearch,
  RefreshCw,
  Save,
  ShieldCheck,
  XCircle,
} from "lucide-react";
import { DOC_TYPE_META } from "../constants/statusCodes";

const STATUS_BADGE = {
  VERIFIED: {
    label: "Đã duyệt",
    cls: "bg-emerald-50 text-emerald-700 border-emerald-200",
  },
  MODIFIED: {
    label: "Đã chỉnh sửa",
    cls: "bg-sky-50 text-sky-700 border-sky-200",
  },
  REJECTED: {
    label: "Từ chối",
    cls: "bg-rose-50 text-rose-700 border-rose-200",
  },
  UNVERIFIED: {
    label: "Chờ xác minh",
    cls: "bg-amber-50 text-amber-700 border-amber-200",
  },
};

export default function ThreeLayerVerificationTable({
  fields = [],
  loading = false,
  saving = false,
  readOnly = false,
  onRefresh,
  onSaveDecisions,
  onJumpToField,
}) {
  const [drafts, setDrafts] = useState({});
  const [docFilter, setDocFilter] = useState("ALL");

  useEffect(() => {
    setDrafts((previous) => {
      const next = {};
      for (const f of fields) {
        const source = JSON.stringify([f.fieldVerificationId, f.fileId, f.pageNumber, f.rawValue,
          f.normalizedValue, f.verificationStatus, f.verifiedValue, f.verifiedAt, f.fieldRevision]);
        const existing = previous[f.fieldKey];
        next[f.fieldKey] = existing?.source === source ? existing : {
          source,
          expectedFieldRevision: f.fieldRevision,
          verifiedValue: f.verifiedValue ?? f.normalizedValue ?? f.rawValue ?? "",
          verificationStatus: f.verificationStatus || "UNVERIFIED",
        };
      }
      return next;
    });
  }, [fields]);

  const docTypesPresent = useMemo(() => {
    const set = new Set(fields.map((f) => f.docType).filter(Boolean));
    return Array.from(set);
  }, [fields]);

  const visibleFields = useMemo(() => {
    if (docFilter === "ALL") return fields;
    return fields.filter((f) => f.docType === docFilter);
  }, [fields, docFilter]);

  const verifiedCount = useMemo(
    () =>
      fields.filter(
        (f) =>
          f.verificationStatus === "VERIFIED" ||
          f.verificationStatus === "MODIFIED"
      ).length,
    [fields]
  );

  const dirtyDecisions = useMemo(() => {
    const out = [];
    for (const f of fields) {
      const d = drafts[f.fieldKey];
      if (!d) continue;
      const origVal = f.verifiedValue ?? "";
      const origStatus = f.verificationStatus || "UNVERIFIED";
      if (
        d.verificationStatus !== "UNVERIFIED" &&
        (d.verifiedValue !== origVal || d.verificationStatus !== origStatus)
      ) {
        out.push({
          fieldKey: f.fieldKey,
          expectedFieldRevision: d.expectedFieldRevision,
          verifiedValue: d.verifiedValue,
          verificationStatus: d.verificationStatus,
        });
      }
    }
    return out;
  }, [fields, drafts]);

  const updateDraft = (fieldKey, patch) => {
    setDrafts((prev) => ({
      ...prev,
      [fieldKey]: {
        ...(prev[fieldKey] || { verifiedValue: "", verificationStatus: "UNVERIFIED" }),
        ...patch,
      },
    }));
  };

  const handleAcceptAllNormalized = () => {
    const next = { ...drafts };
    for (const f of fields) {
      const cur = next[f.fieldKey] || {};
      if (!String(f.normalizedValue ?? "").trim()) continue;
      if (cur.verificationStatus === "UNVERIFIED" || !cur.verificationStatus) {
        next[f.fieldKey] = {
          ...cur,
          verifiedValue: f.normalizedValue,
          verificationStatus: "VERIFIED",
        };
      }
    }
    setDrafts(next);
  };

  const handleSubmit = async () => {
    if (!dirtyDecisions.length || !onSaveDecisions) return;
    await onSaveDecisions(dirtyDecisions);
  };

  if (loading) {
    return (
      <div className="p-6 text-center text-[12px] text-slate-500">
        Đang tải bảng đối chiếu dữ liệu 3 lớp...
      </div>
    );
  }

  if (!fields.length) {
    return (
      <div className="p-6 text-center flex flex-col items-center gap-2.5">
        <FileSearch className="size-7 text-slate-300" aria-hidden="true" />
        <p className="text-[13px] font-semibold text-slate-700">
          Chưa có trường dữ liệu trích xuất 3 lớp
        </p>
        <p className="text-[11px] text-slate-500 max-w-sm">
          Sau khi dịch vụ AI/OCR hoàn tất bóc tách 15 trường thông tin trọng yếu,
          bảng đối chiếu 3 lớp (Gốc – Chuẩn hóa – Đã duyệt) sẽ hiển thị tại đây.
        </p>
        {onRefresh && (
          <button
            type="button"
            onClick={onRefresh}
            className="mt-1 inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg border border-slate-200 bg-white hover:bg-slate-50 text-[11px] font-semibold text-slate-700"
          >
            <RefreshCw className="size-3.5" />
            <span>Tải lại dữ liệu AI</span>
          </button>
        )}
      </div>
    );
  }

  return (
    <div className="flex flex-col gap-3 p-4">
      {/* Header & Progress */}
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <div className="flex items-center gap-2">
            <h3 className="text-[13px] font-semibold text-slate-900">
              Bảng đối chiếu dữ liệu 3 lớp
            </h3>
            <span
              className={`px-2 py-0.5 rounded-full text-[11px] font-semibold tabular-nums ${
                verifiedCount === fields.length
                  ? "bg-emerald-50 text-emerald-700"
                  : "bg-amber-50 text-amber-700"
              }`}
            >
              {verifiedCount}/{fields.length} đã xác minh
            </span>
          </div>
          <p className="text-[11px] text-slate-500 mt-0.5">
            Gốc AI (raw) → Chuẩn hóa (normalized) → Cán bộ duyệt (verified). Bấm số trang để nhảy thẳng tới PDF.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-1.5">
          {!readOnly && (
            <>
              <button
                type="button"
                onClick={handleAcceptAllNormalized}
                className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-lg border border-emerald-200 bg-emerald-50 hover:bg-emerald-100 text-emerald-700 text-[11px] font-semibold transition-colors"
              >
                <CheckCheck className="size-3.5" />
                <span>Duyệt khớp chuẩn hóa</span>
              </button>
              <button
                type="button"
                disabled={saving || dirtyDecisions.length === 0}
                onClick={handleSubmit}
                className="inline-flex items-center gap-1 px-3 py-1.5 rounded-lg bg-sky-700 hover:bg-sky-800 text-white text-[11px] font-semibold transition-colors disabled:opacity-45"
              >
                <Save className="size-3.5" />
                <span>
                  {saving
                    ? "Đang lưu..."
                    : `Lưu xác minh (${dirtyDecisions.length})`}
                </span>
              </button>
            </>
          )}
        </div>
      </div>

      {/* Filter pills by docType */}
      {docTypesPresent.length > 1 && (
        <div className="flex flex-wrap items-center gap-1.5">
          <button
            type="button"
            onClick={() => setDocFilter("ALL")}
            className={`px-2.5 py-1 rounded-full text-[11px] font-medium transition-colors ${
              docFilter === "ALL"
                ? "bg-slate-900 text-white"
                : "bg-slate-100 text-slate-600 hover:bg-slate-200"
            }`}
          >
            Tất cả ({fields.length})
          </button>
          {docTypesPresent.map((dt) => (
            <button
              key={dt}
              type="button"
              onClick={() => setDocFilter(dt)}
              className={`px-2.5 py-1 rounded-full text-[11px] font-medium transition-colors ${
                docFilter === dt
                  ? "bg-sky-700 text-white"
                  : "bg-slate-100 text-slate-600 hover:bg-slate-200"
              }`}
            >
              {DOC_TYPE_META[dt]?.shortTitle || dt}
            </button>
          ))}
        </div>
      )}

      {/* Field rows (compact card-table layout tailored for left review column) */}
      <div className="flex flex-col gap-2.5">
        {visibleFields.map((field) => {
          const draft = drafts[field.fieldKey] || {
            verifiedValue: field.verifiedValue ?? field.normalizedValue ?? "",
            verificationStatus: field.verificationStatus || "UNVERIFIED",
          };
          const badge =
            STATUS_BADGE[draft.verificationStatus] || STATUS_BADGE.UNVERIFIED;
          const pct =
            typeof field.confidence === "number"
              ? Math.round(
                  field.confidence <= 1 ? field.confidence * 100 : field.confidence
                )
              : null;

          return (
            <div
              key={field.fieldVerificationId || field.fieldKey}
              className="rounded-xl border border-slate-200 bg-white p-3 flex flex-col gap-2 hover:border-sky-300 transition-colors"
            >
              {/* Row Header */}
              <div className="flex items-start justify-between gap-2">
                <div className="min-w-0">
                  <div className="flex flex-wrap items-center gap-1.5">
                    <span className="text-[12px] font-semibold text-slate-900">
                      {field.fieldLabel || field.fieldKey}
                    </span>
                    <span className="text-[10px] font-mono text-slate-400">
                      {field.fieldKey.split("@")[0]}
                    </span>
                    {pct !== null && (
                      <span className="px-1.5 py-0.5 rounded bg-slate-100 text-slate-600 font-mono text-[10px] tabular-nums">
                        {pct}%
                      </span>
                    )}
                  </div>
                </div>

                <div className="flex items-center gap-1.5 shrink-0">
                  <span
                    className={`px-1.5 py-0.5 rounded border text-[10px] font-semibold ${badge.cls}`}
                  >
                    {badge.label}
                  </span>
                  {field.pageNumber > 0 && (
                    <button
                      type="button"
                      onClick={() => onJumpToField?.(field)}
                      title={`Mở tài liệu tại Trang ${field.pageNumber}`}
                      className="inline-flex items-center gap-1 px-2 py-0.5 rounded-md bg-sky-50 hover:bg-sky-100 text-sky-700 text-[10px] font-semibold transition-colors"
                    >
                      <Eye className="size-3" />
                      <span>Tr.{field.pageNumber} →</span>
                    </button>
                  )}
                </div>
              </div>

              {/* 3 Layers Grid */}
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-1.5 text-[11px]">
                <div className="rounded-lg bg-slate-50 border border-slate-100 px-2.5 py-1.5">
                  <span className="block text-[10px] font-semibold uppercase tracking-wide text-slate-400">
                    1. Gốc AI (raw)
                  </span>
                  <span className="text-slate-700 break-words">
                    {field.rawValue || "—"}
                  </span>
                </div>
                <div className="rounded-lg bg-sky-50/50 border border-sky-100 px-2.5 py-1.5">
                  <span className="block text-[10px] font-semibold uppercase tracking-wide text-sky-600">
                    2. Chuẩn hóa (normalized)
                  </span>
                  <span className="text-slate-900 font-medium break-words">
                    {field.normalizedValue || "—"}
                  </span>
                </div>
              </div>

              {/* Layer 3: Reviewer Verified Value */}
              <div className="flex flex-col gap-1.5 pt-1">
                <div className="flex items-center justify-between text-[10px]">
                  <span className="font-semibold uppercase tracking-wide text-emerald-700 inline-flex items-center gap-1">
                    <ShieldCheck className="size-3" />
                    3. Cán bộ xác minh (verified)
                  </span>
                  {field.verifiedBy && (
                    <span className="text-slate-400">
                      Bởi <strong>{field.verifiedBy}</strong>
                    </span>
                  )}
                </div>

                <div className="flex items-center gap-1.5">
                  <input
                    type="text"
                    disabled={readOnly}
                    value={draft.verifiedValue}
                    onChange={(e) => {
                      const val = e.target.value;
                      const normalized = field.normalizedValue ?? "";
                      updateDraft(field.fieldKey, {
                        verifiedValue: val,
                        verificationStatus:
                          val !== normalized ? "MODIFIED" : "VERIFIED",
                      });
                    }}
                    placeholder="Nhập giá trị xác minh..."
                    className="flex-1 min-w-0 h-8 px-2.5 rounded-lg border border-slate-200 bg-white text-[12px] text-slate-900 focus:outline-none focus:ring-2 focus:ring-sky-500/20 focus:border-sky-500 disabled:bg-slate-50"
                  />
                  {!readOnly && (
                    <>
                      <button
                        type="button"
                        disabled={!draft.verifiedValue.trim()}
                        title="Xác nhận khớp (VERIFIED)"
                        onClick={() =>
                          updateDraft(field.fieldKey, {
                            verifiedValue:
                              draft.verifiedValue ||
                              field.normalizedValue ||
                              field.rawValue ||
                              "",
                            verificationStatus:
                              (draft.verifiedValue || "") !==
                              (field.normalizedValue ?? "")
                                ? "MODIFIED"
                                : "VERIFIED",
                          })
                        }
                        className={`h-8 px-2 rounded-lg border text-[11px] font-semibold inline-flex items-center gap-1 transition-colors ${
                          draft.verificationStatus === "VERIFIED" ||
                          draft.verificationStatus === "MODIFIED"
                            ? "bg-emerald-600 border-emerald-600 text-white"
                            : "bg-white border-slate-200 text-emerald-700 hover:bg-emerald-50"
                        }`}
                      >
                        <CheckCircle2 className="size-3.5" />
                      </button>
                      <button
                        type="button"
                        title="Từ chối giá trị (REJECTED)"
                        onClick={() =>
                          updateDraft(field.fieldKey, {
                            verificationStatus: "REJECTED",
                          })
                        }
                        className={`h-8 px-2 rounded-lg border text-[11px] font-semibold inline-flex items-center gap-1 transition-colors ${
                          draft.verificationStatus === "REJECTED"
                            ? "bg-rose-600 border-rose-600 text-white"
                            : "bg-white border-slate-200 text-rose-600 hover:bg-rose-50"
                        }`}
                      >
                        <XCircle className="size-3.5" />
                      </button>
                    </>
                  )}
                </div>
              </div>
            </div>
          );
        })}
      </div>
    </div>
  );
}

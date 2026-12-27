import { useEffect, useMemo, useState } from "react";
import {
  CheckCheck,
  ChevronDown,
  CheckCircle2,
  Eye,
  FileSearch,
  RefreshCw,
  Save,
  Undo2,
  ShieldCheck,
  XCircle,
} from "lucide-react";
import { DOC_TYPE_META } from "../constants/statusCodes";

import { bulkCandidates, groupFields, isVerified, reviewReason } from "./verificationGroups";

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
  const [filter, setFilter] = useState(null);
  const [openType, setOpenType] = useState(null);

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
          verifiedValue: f.verifiedValue ?? f.normalizedValue ?? "",
          verificationStatus: f.verificationStatus || "UNVERIFIED",
        };
      }
      return next;
    });
  }, [fields]);

  const verifiedCount = fields.filter(isVerified).length;
  const remaining = fields.length - verifiedCount;
  const activeFilter = filter ?? (remaining && !readOnly ? "pending" : "all");
  const groups = groupFields(fields, activeFilter);

  const dirtyDecisions = useMemo(() => {
    const out = [];
    for (const f of fields) {
      const d = drafts[f.fieldKey];
      if (!d || d.expectedFieldRevision !== f.fieldRevision) continue;
      if (d.verificationStatus !== "REJECTED" && !String(d.verifiedValue).trim()) continue;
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

  const dirtyKeys = new Set(dirtyDecisions.map(d => d.fieldKey));

  const updateDraft = (fieldKey, patch) => {
    setDrafts((prev) => ({
      ...prev,
      [fieldKey]: {
        ...(prev[fieldKey] || { verifiedValue: "", verificationStatus: "UNVERIFIED" }),
        ...patch,
      },
    }));
  };

  const acceptGroup = (candidates) => {
    setDrafts(previous => {
      const next = { ...previous };
      for (const field of candidates) {
        next[field.fieldKey] = {
          ...previous[field.fieldKey],
          verifiedValue: field.normalizedValue,
          verificationStatus: "VERIFIED",
        };
      }
      return next;
    });
  };

  const handleSubmit = async () => {
    if (saving || readOnly || !dirtyDecisions.length || !onSaveDecisions) return;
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
          Sau khi dịch vụ AI/OCR hoàn tất trích xuất dữ liệu,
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
    <div className="flex flex-col p-3 gap-3">
      <div className="flex items-center justify-between flex-wrap gap-2">
        <h3 className="font-semibold text-[13px] text-slate-900">Đối chiếu 3 lớp</h3>
        <span aria-live="polite" className={`rounded-full px-2 py-1 text-[11px] font-semibold tabular-nums ${remaining ? "bg-sky-50 text-sky-800" : "bg-emerald-50 text-emerald-800"}`}>
          {verifiedCount}/{fields.length} đã xác minh
        </span>
      </div>
      <div role="group" aria-label="Lọc trạng thái xác minh" className="flex gap-1 flex-wrap text-[11px] font-semibold">
        {[["all", "Tất cả", fields.length], ["pending", "Cần xử lý", remaining], ["verified", "Đã duyệt", verifiedCount]].map(([key, label, count]) => (
          <button key={key} type="button" aria-pressed={activeFilter === key}
            onClick={() => setFilter(key)}
            className="rounded-full px-2.5 py-1.5 bg-slate-100 text-slate-600 hover:bg-slate-200 aria-pressed:bg-sky-700 aria-pressed:text-white">
            {label} ({count})
          </button>
        ))}
      </div>
      {!readOnly && (
        <div className="sticky top-[72px] z-10 flex items-center justify-between gap-2 flex-wrap bg-white py-1 border-b border-slate-100">
          <span className="text-[11px] text-slate-600">Lưu thay đổi ở tất cả các nhóm</span>
          <button type="button" disabled={saving || !dirtyDecisions.length} onClick={handleSubmit}
            className="inline-flex items-center gap-1 px-3 py-2 rounded-lg bg-sky-700 hover:bg-sky-800 text-white text-[11px] font-semibold disabled:opacity-45">
            <Save className="size-3.5" />
            {saving ? "Đang lưu..." : `Lưu xác minh (${dirtyDecisions.length})`}
          </button>
        </div>
      )}
      {!groups.length && (
        <p role="status" className="py-4 text-center text-xs text-slate-600">
          {remaining ? "Chưa có trường đã duyệt." : "Đã xác minh tất cả các trường."}
        </p>
      )}
      {groups.map(({ type, items, done, priority, visible }) => {
        const expanded = type === openType;
        const title = DOC_TYPE_META[type]?.shortTitle || type;
        const candidates = bulkCandidates(visible, drafts);
        const changed = items.filter(f => dirtyKeys.has(f.fieldKey)).length;
        return (
          <section key={type} className={`rounded-xl border overflow-hidden ${expanded ? "border-sky-300" : "border-slate-200"}`}>
            <button type="button" aria-expanded={expanded} onClick={() => setOpenType(expanded ? null : type)}
              className="w-full flex items-center gap-2 px-3 py-2.5 text-left hover:bg-slate-50 aria-expanded:bg-sky-50">
              <ChevronDown className={`shrink-0 size-4 text-slate-500 ${expanded ? "" : "-rotate-90"}`} />
              <span className="flex-1 text-[13px] font-semibold text-slate-900">
                {title}
                {activeFilter !== "verified" && priority > 0 && (
                  <span className="block text-amber-800 text-[11px] font-medium">{priority} cần xem riêng</span>
                )}
                {!!changed && <span className="block text-sky-700 text-[11px]">{changed} chưa lưu</span>}
              </span>
              <span className={`text-[11px] font-semibold tabular-nums ${done === items.length ? "text-emerald-700" : "text-slate-600"}`}>
                {done}/{items.length} đã duyệt
              </span>
            </button>
            {expanded && (
              <>
                {!readOnly && candidates.length > 0 && (
                  <div className="flex flex-wrap items-center justify-between gap-1 border-t border-slate-100 px-3 py-2">
                    <span className="text-[11px] text-slate-600">Chỉ chọn sau khi đối chiếu PDF</span>
                    <button type="button" disabled={saving} onClick={() => acceptGroup(candidates)}
                      className="inline-flex items-center gap-1 rounded-lg border border-emerald-200 bg-emerald-50 px-2 py-1.5 text-[11px] font-semibold text-emerald-800 hover:bg-emerald-100">
                      <CheckCheck className="size-3.5" />
                      Duyệt khớp chuẩn hóa ({candidates.length})
                    </button>
                  </div>
                )}
                <div key={activeFilter} role="region" aria-label={title} tabIndex={0}
                  className="max-h-[min(48vh,480px)] overflow-y-auto divide-y divide-slate-200 border-t border-slate-200">
                  {visible.map(field => (
                    <FieldRow key={field.fieldVerificationId || field.fieldKey}
                      field={field} draft={drafts[field.fieldKey]}
                      dirty={dirtyKeys.has(field.fieldKey)}
                      readOnly={readOnly} saving={saving} onJumpToField={onJumpToField}
                      updateDraft={updateDraft} />
                  ))}
                </div>
              </>
            )}
          </section>
        );
      })}
    </div>
  );
}

function FieldRow({ field, draft, dirty, readOnly, saving, onJumpToField, updateDraft }) {
  if (!draft) return null;
  const reason = !isVerified(field) && reviewReason(field);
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
      className="bg-white p-3 flex flex-col gap-1.5 scroll-mt-32"
    >
      {/* Row Header */}
      <div className="flex flex-wrap items-center justify-between gap-1">
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-1.5">
            <span className="text-[12px] font-semibold text-slate-900">
              {field.fieldLabel || field.fieldKey}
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
            {dirty ? `${badge.label} · chưa lưu` : reason || badge.label}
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
      <div className="grid grid-cols-2 gap-1.5 text-[11px]">
        <div className="rounded-lg bg-slate-50 border border-slate-100 px-2.5 py-1.5">
          <span className="block text-[10px] font-semibold uppercase tracking-wide text-slate-400">
            1. Gốc AI (raw)
          </span>
          <span className="text-slate-700 [overflow-wrap:anywhere]">
            {field.rawValue ?? "—"}
          </span>
        </div>
        <div className="rounded-lg bg-sky-50/50 border border-sky-100 px-2.5 py-1.5">
          <span className="block text-[10px] font-semibold uppercase tracking-wide text-sky-600">
            2. Chuẩn hóa (normalized)
          </span>
          <span className="text-slate-900 font-medium [overflow-wrap:anywhere]">
            {field.normalizedValue ?? "—"}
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
            aria-label={field.fieldLabel || field.fieldKey}
            disabled={readOnly || saving}
            value={draft.verifiedValue}
            onChange={(e) => {
              const val = e.target.value;
              const normalized = field.normalizedValue ?? "";
              updateDraft(field.fieldKey, {
                edited: true,
                verifiedValue: val,
                verificationStatus:
                  !val.trim() ? "UNVERIFIED" : val !== normalized ? "MODIFIED" : "VERIFIED",
              });
            }}
            placeholder="Nhập giá trị xác minh..."
            className="flex-1 min-w-0 h-8 px-2.5 rounded-lg border border-slate-200 bg-white text-[12px] text-slate-900 focus:outline-none focus:ring-2 focus:ring-sky-500/20 focus:border-sky-500 disabled:bg-slate-50"
          />
          {!readOnly && (
            <>
              {(dirty || draft.edited) && (
                <button type="button" disabled={saving}
                  aria-label={`Hoàn tác ${field.fieldLabel || field.fieldKey}`}
                  title="Khôi phục giá trị trước khi sửa"
                  onClick={() => updateDraft(field.fieldKey, {
                    edited: false,
                    verifiedValue: field.verifiedValue ?? field.normalizedValue ?? "",
                    verificationStatus: field.verificationStatus || "UNVERIFIED",
                  })}
                  className="p-2 rounded-lg text-slate-600 hover:bg-slate-100">
                  <Undo2 className="size-3.5" />
                </button>
              )}
              <button
                type="button"
                aria-label={`Xác nhận ${field.fieldLabel || field.fieldKey}`}
                disabled={saving || !String(draft.verifiedValue).trim()}
                title="Xác nhận khớp (VERIFIED)"
                onClick={() =>
                  updateDraft(field.fieldKey, {
                    verificationStatus: draft.verifiedValue === field.normalizedValue ? "VERIFIED" : "MODIFIED",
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
                disabled={saving}
                aria-label={`Từ chối ${field.fieldLabel || field.fieldKey}`}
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
}

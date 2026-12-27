import { useEffect, useMemo, useState } from "react";
import {
  CheckCheck,
  ChevronDown,
  CheckCircle2,
  Copy,
  Eye,
  FileSearch,
  Loader2,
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

function getFieldSource(field) {
  return JSON.stringify([
    field.fieldVerificationId,
    field.fileId,
    field.pageNumber,
    field.rawValue,
    field.normalizedValue,
    field.verificationStatus,
    field.verifiedValue,
    field.verifiedAt,
    field.fieldRevision,
  ]);
}

function getInitialValue(field) {
  const saved =
      field.verifiedValue !== null && field.verifiedValue !== undefined
          ? String(field.verifiedValue)
          : "";
  if (saved.trim() !== "") return saved;

  const normalized =
      field.normalizedValue !== null && field.normalizedValue !== undefined
          ? String(field.normalizedValue)
          : "";
  if (normalized.trim() !== "") return normalized;

  const raw =
      field.rawValue !== null && field.rawValue !== undefined
          ? String(field.rawValue)
          : "";
  return raw;
}

function buildDraftFromField(field, source = getFieldSource(field)) {
  return {
    source,
    edited: false,
    expectedFieldRevision: field.fieldRevision,
    verifiedValue: getInitialValue(field),
    verificationStatus: field.verificationStatus || "UNVERIFIED",
  };
}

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
  const [openType, setOpenType] = useState(undefined);
  const [savingAction, setSavingAction] = useState(null);

  const isBusy = saving || savingAction !== null;

  useEffect(() => {
    setDrafts((previous) => {
      const next = {};
      for (const f of fields) {
        const source = getFieldSource(f);
        const existing = previous[f.fieldKey];
        next[f.fieldKey] =
            existing?.source === source
                ? existing
                : buildDraftFromField(f, source);
      }
      return next;
    });
  }, [fields]);

  const verifiedCount = fields.filter(isVerified).length;
  const remaining = fields.length - verifiedCount;
  const activeFilter = filter ?? (remaining && !readOnly ? "pending" : "all");
  const groups = groupFields(fields, activeFilter);
  const activeOpenType =
      openType === null
          ? null
          : groups.some((g) => g.type === openType)
              ? openType
              : groups[0]?.type ?? null;

  const dirtyDecisions = useMemo(() => {
    const out = [];
    for (const f of fields) {
      const d = drafts[f.fieldKey];
      if (!d || d.expectedFieldRevision !== f.fieldRevision) continue;
      const nextVal = String(d.verifiedValue ?? "").trim();
      if (d.verificationStatus !== "REJECTED" && !nextVal) continue;
      const origVal = String(f.verifiedValue ?? "").trim();
      const origStatus = f.verificationStatus || "UNVERIFIED";
      if (
          d.verificationStatus !== "UNVERIFIED" &&
          (nextVal !== origVal || d.verificationStatus !== origStatus)
      ) {
        out.push({
          fieldKey: f.fieldKey,
          expectedFieldRevision: d.expectedFieldRevision,
          verifiedValue: nextVal,
          verificationStatus: d.verificationStatus,
        });
      }
    }
    return out;
  }, [fields, drafts]);

  const dirtyKeys = new Set(dirtyDecisions.map((d) => d.fieldKey));

  const updateDraft = (field, patch) => {
    setDrafts((prev) => {
      const current = prev[field.fieldKey] || buildDraftFromField(field);
      return {
        ...prev,
        [field.fieldKey]: {
          ...current,
          ...patch,
        },
      };
    });
  };

  const resetDraft = (field) => {
    updateDraft(field, buildDraftFromField(field));
  };

  const acceptGroup = (candidates) => {
    if (isBusy || readOnly || !candidates?.length) return;
    setDrafts((previous) => {
      const next = { ...previous };
      for (const field of candidates) {
        const val = String(field.normalizedValue ?? "").trim();
        if (!val) continue;
        const current = previous[field.fieldKey] || buildDraftFromField(field);
        next[field.fieldKey] = {
          ...current,
          edited: true,
          verifiedValue: val,
          verificationStatus: "VERIFIED",
        };
      }
      return next;
    });
  };

  const handleSaveSingle = async (field, decision, actionType) => {
    if (isBusy || readOnly) return;
    updateDraft(field, {
      edited: true,
      verifiedValue: decision.verifiedValue,
      verificationStatus: decision.verificationStatus,
    });
    if (!onSaveDecisions) return;
    setSavingAction({ key: field.fieldKey, type: actionType });
    try {
      await onSaveDecisions([decision]);
    } finally {
      setSavingAction(null);
    }
  };

  const handleSubmit = async () => {
    if (isBusy || readOnly || !dirtyDecisions.length || !onSaveDecisions) return;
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
          <span
              aria-live="polite"
              className={`rounded-full px-2 py-1 text-[11px] font-semibold tabular-nums ${
                  remaining ? "bg-sky-50 text-sky-800" : "bg-emerald-50 text-emerald-800"
              }`}
          >
          {verifiedCount}/{fields.length} đã xác minh
        </span>
        </div>

        <div
            role="group"
            aria-label="Lọc trạng thái xác minh"
            className="flex gap-1 flex-wrap text-[11px] font-semibold"
        >
          {[
            ["all", "Tất cả", fields.length],
            ["pending", "Cần xử lý", remaining],
            ["verified", "Đã duyệt", verifiedCount],
          ].map(([key, label, count]) => (
              <button
                  key={key}
                  type="button"
                  aria-pressed={activeFilter === key}
                  onClick={() => setFilter(key)}
                  className="rounded-full px-2.5 py-1.5 bg-slate-100 text-slate-600 hover:bg-slate-200 aria-pressed:bg-sky-700 aria-pressed:text-white"
              >
                {label} ({count})
              </button>
          ))}
        </div>

        {!readOnly && (
            <div className="sticky top-[72px] z-10 flex items-center justify-between gap-2 flex-wrap bg-white py-1 border-b border-slate-100">
          <span className="text-[11px] text-slate-600">
            {dirtyDecisions.length > 0
                ? `Có ${dirtyDecisions.length} thay đổi chưa lưu`
                : "Bấm Xác nhận để lưu từng dòng hoặc duyệt theo nhóm"}
          </span>
              <button
                  type="button"
                  disabled={isBusy || !dirtyDecisions.length}
                  onClick={handleSubmit}
                  className="inline-flex items-center gap-1 px-3 py-2 rounded-lg bg-sky-700 hover:bg-sky-800 text-white text-[11px] font-semibold disabled:opacity-45 disabled:cursor-not-allowed"
              >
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
          const expanded = type === activeOpenType;
          const title = DOC_TYPE_META[type]?.shortTitle || type;
          const candidates = bulkCandidates(visible, drafts);
          const changed = items.filter((f) => dirtyKeys.has(f.fieldKey)).length;

          return (
              <section
                  key={type}
                  className={`rounded-xl border overflow-hidden ${
                      expanded ? "border-sky-300" : "border-slate-200"
                  }`}
              >
                <button
                    type="button"
                    aria-expanded={expanded}
                    onClick={() => setOpenType(expanded ? null : type)}
                    className="w-full flex items-center gap-2 px-3 py-2.5 text-left hover:bg-slate-50 aria-expanded:bg-sky-50"
                >
                  <ChevronDown
                      className={`shrink-0 size-4 text-slate-500 ${expanded ? "" : "-rotate-90"}`}
                  />
                  <span className="flex-1 text-[13px] font-semibold text-slate-900">
                {title}
                    {activeFilter !== "verified" && priority > 0 && (
                        <span className="block text-amber-800 text-[11px] font-medium">
                    {priority} cần xem riêng
                  </span>
                    )}
                    {!!changed && (
                        <span className="block text-sky-700 text-[11px]">
                    {changed} chưa lưu
                  </span>
                    )}
              </span>
                  <span
                      className={`text-[11px] font-semibold tabular-nums ${
                          done === items.length ? "text-emerald-700" : "text-slate-600"
                      }`}
                  >
                {done}/{items.length} đã duyệt
              </span>
                </button>

                {expanded && (
                    <>
                      {!readOnly && candidates.length > 0 && (
                          <div className="flex flex-wrap items-center justify-between gap-1 border-t border-slate-100 px-3 py-2">
                    <span className="text-[11px] text-slate-600">
                      Chỉ chọn sau khi đối chiếu PDF
                    </span>
                            <button
                                type="button"
                                disabled={isBusy}
                                onClick={() => acceptGroup(candidates)}
                                className="inline-flex items-center gap-1 rounded-lg border border-emerald-200 bg-emerald-50 px-2 py-1.5 text-[11px] font-semibold text-emerald-800 hover:bg-emerald-100 disabled:opacity-45 disabled:cursor-not-allowed"
                            >
                              <CheckCheck className="size-3.5" />
                              Duyệt khớp chuẩn hóa ({candidates.length})
                            </button>
                          </div>
                      )}

                      <div
                          key={activeFilter}
                          role="region"
                          aria-label={title}
                          tabIndex={0}
                          className="max-h-[min(48vh,480px)] overflow-y-auto divide-y divide-slate-200 border-t border-slate-200"
                      >
                        {visible.map((field) => (
                            <FieldRow
                                key={field.fieldVerificationId || field.fieldKey}
                                field={field}
                                draft={drafts[field.fieldKey]}
                                dirty={dirtyKeys.has(field.fieldKey)}
                                readOnly={readOnly}
                                isBusy={isBusy}
                                savingType={
                                  savingAction?.key === field.fieldKey ? savingAction.type : null
                                }
                                onJumpToField={onJumpToField}
                                updateDraft={updateDraft}
                                resetDraft={resetDraft}
                                onSaveSingle={handleSaveSingle}
                            />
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

function ReadonlyLayerCard({
                             label,
                             value,
                             variant,
                             canCopy,
                             onCopy,
                           }) {
  const display = value !== null && value !== undefined && String(value).trim() !== ""
      ? String(value)
      : null;

  const isRaw = variant === "raw";
  const baseCls = isRaw
      ? "rounded-lg bg-slate-50 border border-slate-100 px-2.5 py-1.5 text-left"
      : "rounded-lg bg-sky-50/50 border border-sky-100 px-2.5 py-1.5 text-left";
  const hoverCls = isRaw
      ? "hover:bg-slate-100 hover:border-slate-300 cursor-pointer transition-colors"
      : "hover:bg-sky-50 hover:border-sky-300 cursor-pointer transition-colors";
  const labelCls = isRaw
      ? "flex items-center justify-between gap-1 text-[10px] font-semibold uppercase tracking-wide text-slate-400"
      : "flex items-center justify-between gap-1 text-[10px] font-semibold uppercase tracking-wide text-sky-600";
  const valueCls = isRaw
      ? "block text-slate-700 [overflow-wrap:anywhere]"
      : "block text-slate-900 font-medium [overflow-wrap:anywhere]";

  if (canCopy && display) {
    return (
        <button
            type="button"
            onClick={() => onCopy(display)}
            title="Bấm để chép xuống ô 3 (không sửa dữ liệu gốc)"
            className={`${baseCls} ${hoverCls}`}
        >
        <span className={labelCls}>
          <span>{label}</span>
          <Copy className="size-3 shrink-0 opacity-70" />
        </span>
          <span className={valueCls}>{display}</span>
        </button>
    );
  }

  return (
      <div className={baseCls}>
      <span className={labelCls}>
        <span>{label}</span>
      </span>
        <span className={valueCls}>{display ?? "—"}</span>
      </div>
  );
}

function FieldRow({
                    field,
                    draft,
                    dirty,
                    readOnly,
                    isBusy,
                    savingType,
                    onJumpToField,
                    updateDraft,
                    resetDraft,
                    onSaveSingle,
                  }) {
  if (!draft) return null;

  const reason = !isVerified(field) && reviewReason(field);
  const badge = STATUS_BADGE[draft.verificationStatus] || STATUS_BADGE.UNVERIFIED;
  const pct =
      typeof field.confidence === "number"
          ? Math.round(field.confidence <= 1 ? field.confidence * 100 : field.confidence)
          : null;

  const trimmedVal = String(draft.verifiedValue ?? "").trim();
  const trimmedNorm = String(field.normalizedValue ?? "").trim();
  const origVal = String(field.verifiedValue ?? "").trim();
  const origStatus = field.verificationStatus || "UNVERIFIED";
  const initialVal = getInitialValue(field);

  const hasValue = Boolean(trimmedVal);
  const nextConfirmStatus = trimmedVal === trimmedNorm ? "VERIFIED" : "MODIFIED";
  const isSavedApproved =
      !dirty && origStatus === nextConfirmStatus && origVal === trimmedVal && hasValue;
  const isSavedRejected = !dirty && origStatus === "REJECTED" && draft.verificationStatus === "REJECTED";
  const isRejectedDraft = draft.verificationStatus === "REJECTED";
  const isSavingConfirm = savingType === "confirm";
  const isSavingReject = savingType === "reject";

  const isChangedFromBase =
      trimmedVal !== initialVal.trim() || draft.verificationStatus !== origStatus;
  const showUndo = !isSavedApproved && !isSavedRejected && (dirty || isChangedFromBase);
  const needsConfirmAfterEdit =
      draft.edited && draft.verificationStatus === "UNVERIFIED" && hasValue;

  const handleValueChange = (val) => {
    const nextTrimmed = val.trim();
    if (!nextTrimmed) {
      updateDraft(field, {
        edited: true,
        verifiedValue: val,
        verificationStatus: "UNVERIFIED",
      });
      return;
    }
    const nextStatus =
        origStatus === "VERIFIED" || origStatus === "MODIFIED"
            ? nextTrimmed === trimmedNorm
                ? "VERIFIED"
                : "MODIFIED"
            : origStatus === "REJECTED" || draft.verificationStatus === "REJECTED"
                ? "UNVERIFIED"
                : draft.verificationStatus;
    updateDraft(field, {
      edited: true,
      verifiedValue: val,
      verificationStatus: nextStatus,
    });
  };

  const handleConfirm = () => {
    if (isBusy || readOnly || !hasValue || isSavedApproved) return;
    onSaveSingle(
        field,
        {
          fieldKey: field.fieldKey,
          expectedFieldRevision: draft.expectedFieldRevision,
          verifiedValue: trimmedVal,
          verificationStatus: nextConfirmStatus,
        },
        "confirm"
    );
  };

  const handleReject = () => {
    if (isBusy || readOnly || isSavedRejected) return;
    onSaveSingle(
        field,
        {
          fieldKey: field.fieldKey,
          expectedFieldRevision: draft.expectedFieldRevision,
          verifiedValue: trimmedVal,
          verificationStatus: "REJECTED",
        },
        "reject"
    );
  };

  return (
      <div className="bg-white p-3 flex flex-col gap-1.5 scroll-mt-32">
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
          <span className={`px-1.5 py-0.5 rounded border text-[10px] font-semibold ${badge.cls}`}>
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

        <div className="grid grid-cols-2 gap-1.5 text-[11px]">
          <ReadonlyLayerCard
              label="1. Gốc AI (raw)"
              value={field.rawValue}
              variant="raw"
              canCopy={!readOnly && !isBusy}
              onCopy={handleValueChange}
          />
          <ReadonlyLayerCard
              label="2. Chuẩn hóa (normalized)"
              value={field.normalizedValue}
              variant="normalized"
              canCopy={!readOnly && !isBusy}
              onCopy={handleValueChange}
          />
        </div>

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

          <div className="flex flex-col gap-1.5">
            <input
                type="text"
                aria-label={field.fieldLabel || field.fieldKey}
                disabled={readOnly || isBusy}
                value={draft.verifiedValue}
                onChange={(e) => handleValueChange(e.target.value)}
                placeholder="Nhập giá trị theo PDF/ảnh gốc..."
                className="w-full min-w-0 h-8 px-2.5 rounded-lg border border-slate-200 bg-white text-[12px] text-slate-900 focus:outline-none focus:ring-2 focus:ring-sky-500/20 focus:border-sky-500 disabled:bg-slate-50"
            />

            {!readOnly && !hasValue && !isRejectedDraft && (
                <p className="text-[10px] text-amber-700">
                  Nhập giá trị theo bản gốc ở ô Lớp 3 để bấm Xác nhận, hoặc bấm Từ chối nếu thiếu trên giấy tờ.
                </p>
            )}
            {!readOnly && needsConfirmAfterEdit && (
                <p className="text-[10px] text-sky-700">
                  Đã cập nhật ô 3 — bấm Xác nhận để lưu xuống hệ thống.
                </p>
            )}

            {!readOnly && (
                <div className="flex items-center justify-end gap-1.5 flex-wrap">
                  {showUndo && (
                      <button
                          type="button"
                          disabled={isBusy}
                          aria-label={`Hoàn tác ${field.fieldLabel || field.fieldKey}`}
                          title="Khôi phục giá trị và trạng thái từ hệ thống"
                          onClick={() => resetDraft(field)}
                          className="h-7 px-2 rounded-lg text-[11px] font-medium text-slate-600 hover:bg-slate-100 inline-flex items-center gap-1 disabled:opacity-45 disabled:cursor-not-allowed"
                      >
                        <Undo2 className="size-3.5" />
                        <span>Hoàn tác</span>
                      </button>
                  )}

                  <button
                      type="button"
                      aria-label={`Xác nhận ${field.fieldLabel || field.fieldKey}`}
                      disabled={isBusy || !hasValue || isSavedApproved}
                      title={
                        !hasValue
                            ? "Cần nhập giá trị ở ô Lớp 3 trước khi xác nhận"
                            : isSavedApproved
                                ? "Đã lưu xác nhận trên hệ thống"
                                : "Lưu xác nhận giá trị ở Lớp 3"
                      }
                      onClick={handleConfirm}
                      className={`h-7 px-2.5 rounded-lg border text-[11px] font-semibold inline-flex items-center gap-1 transition-colors whitespace-nowrap ${
                          isSavedApproved
                              ? "bg-emerald-50 border-emerald-200 text-emerald-700 cursor-default"
                              : !hasValue
                                  ? "bg-slate-100 border-slate-200 text-slate-400 cursor-not-allowed"
                                  : "bg-emerald-600 border-emerald-600 text-white hover:bg-emerald-700 disabled:opacity-60 disabled:cursor-not-allowed"
                      }`}
                  >
                    {isSavingConfirm ? (
                        <Loader2 className="size-3.5 animate-spin" />
                    ) : (
                        <CheckCircle2 className="size-3.5" />
                    )}
                    <span>
                  {isSavingConfirm
                      ? "Đang lưu..."
                      : isSavedApproved
                          ? "Đã xác nhận"
                          : "Xác nhận"}
                </span>
                  </button>

                  <button
                      type="button"
                      disabled={isBusy || isSavedRejected}
                      aria-label={`Từ chối ${field.fieldLabel || field.fieldKey}`}
                      title={
                        isSavedRejected
                            ? "Đã lưu từ chối trên hệ thống"
                            : "Lưu trạng thái từ chối (REJECTED)"
                      }
                      onClick={handleReject}
                      className={`h-7 px-2.5 rounded-lg border text-[11px] font-semibold inline-flex items-center gap-1 transition-colors whitespace-nowrap ${
                          isSavedRejected
                              ? "bg-rose-50 border-rose-200 text-rose-700 cursor-default"
                              : isRejectedDraft
                                  ? "bg-rose-600 border-rose-600 text-white hover:bg-rose-700 disabled:opacity-60"
                                  : "bg-white border-rose-200 text-rose-600 hover:bg-rose-50 disabled:opacity-45 disabled:cursor-not-allowed"
                      }`}
                  >
                    {isSavingReject ? (
                        <Loader2 className="size-3.5 animate-spin" />
                    ) : (
                        <XCircle className="size-3.5" />
                    )}
                    <span>
                  {isSavingReject
                      ? "Đang lưu..."
                      : isSavedRejected
                          ? "Đã từ chối"
                          : "Từ chối"}
                </span>
                  </button>
                </div>
            )}
          </div>
        </div>
      </div>
  );
}
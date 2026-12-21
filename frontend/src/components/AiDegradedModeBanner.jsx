import { Clock, RefreshCw, Wrench } from "lucide-react";

/**
 * RFP OPS-01 & Section 6:
 * "On extraction outage, preserve authorized document viewing and manual checklist work,
 *  label degraded mode and record added effort."
 */
export default function AiDegradedModeBanner({
  degradedState,
  manualEffortMinutes,
  onChangeEffortMinutes,
  retrying = false,
  onRetryAi,
  onExitManualMode,
}) {
  if (!degradedState?.isDegraded) return null;

  return (
    <div
      role="status"
      className="rounded-xl border-2 border-amber-300 bg-amber-50 px-4 py-3.5 flex flex-col gap-2.5 text-[12px] text-amber-950"
    >
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex items-start gap-2.5 flex-1 min-w-0">
          <Wrench className="size-4 text-amber-700 shrink-0 mt-0.5" aria-hidden="true" />
          <div className="flex flex-col gap-1">
            <div className="flex flex-wrap items-center gap-2">
              <strong className="text-[13px] font-semibold text-amber-950">
                CHẾ ĐỘ GIẢM CẤP (DEGRADED MODE — AI/OCR GIÁN ĐOẠN)
              </strong>
              <span className="px-1.5 py-0.5 rounded bg-amber-200/80 text-amber-900 font-mono text-[10px] font-semibold">
                MANUAL FALLBACK · OPS-01
              </span>
            </div>
            <p className="text-amber-900 leading-relaxed">{degradedState.reason}</p>
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-2 shrink-0">
          <button
            type="button"
            disabled={retrying}
            onClick={onRetryAi}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-amber-600 hover:bg-amber-700 text-white text-[11px] font-semibold transition-colors disabled:opacity-50"
          >
            <RefreshCw className={`size-3.5 ${retrying ? "animate-spin" : ""}`} />
            <span>{retrying ? "Đang kiểm tra..." : "Thử kết nối lại AI"}</span>
          </button>
          {!degradedState.autoDetected && onExitManualMode && (
            <button
              type="button"
              onClick={onExitManualMode}
              className="px-2.5 py-1.5 rounded-lg border border-amber-300 bg-white hover:bg-amber-100 text-amber-900 text-[11px] font-semibold"
            >
              Tắt chế độ thủ công
            </button>
          )}
        </div>
      </div>

      {/* Record added manual effort minutes per RFP Section 6 */}
      <div className="flex flex-wrap items-center justify-between gap-2 pt-2 border-t border-amber-200/80 text-[11px]">
        <span className="text-amber-900">
          Xem PDF gốc &amp; nút <strong>Chấp nhận / Sửa phân loại</strong> thủ công trên từng tệp đã được mở khóa.
        </span>
        <label className="inline-flex items-center gap-1.5 font-medium text-amber-950">
          <Clock className="size-3.5 text-amber-700" />
          <span>Thời gian rà soát thủ công phát sinh (phút):</span>
          <input
            type="number"
            min={1}
            max={240}
            value={manualEffortMinutes}
            onChange={(e) => onChangeEffortMinutes?.(Math.max(1, Number(e.target.value) || 1))}
            className="w-16 h-7 px-2 rounded-md border border-amber-300 bg-white text-center font-semibold text-slate-900 tabular-nums"
          />
        </label>
      </div>
    </div>
  );
}

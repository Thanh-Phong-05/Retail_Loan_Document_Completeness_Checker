import { AlertOctagon, RefreshCw, X } from "lucide-react";

export default function VersionConflictBanner({
  conflict,
  reloading = false,
  onReload,
  onDismiss,
}) {
  if (!conflict?.isConflict) return null;

  return (
    <div
      role="alert"
      className="rounded-xl border-2 border-rose-300 bg-rose-50 px-4 py-3.5 flex flex-wrap items-start justify-between gap-3 text-[12px] text-rose-900 shadow-xs"
    >
      <div className="flex items-start gap-2.5 min-w-0 flex-1">
        <AlertOctagon className="size-5 text-rose-600 shrink-0 mt-0.5" aria-hidden="true" />
        <div className="flex flex-col gap-1 min-w-0">
          <div className="flex flex-wrap items-center gap-2">
            <strong className="text-[13px] font-semibold text-rose-950">
              {conflict.headline || "Xung đột phiên bản hồ sơ (HTTP 409 Conflict)"}
            </strong>
            {conflict.code && (
              <span className="px-1.5 py-0.5 rounded bg-rose-100 border border-rose-200 font-mono text-[10px] font-semibold text-rose-800">
                {conflict.code}
              </span>
            )}
          </div>
          <p className="text-rose-800 leading-relaxed">{conflict.message}</p>
        </div>
      </div>

      <div className="flex items-center gap-2 shrink-0">
        <button
          type="button"
          disabled={reloading}
          onClick={onReload}
          className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-rose-600 hover:bg-rose-700 text-white text-[12px] font-semibold transition-colors disabled:opacity-50"
        >
          <RefreshCw className={`size-3.5 ${reloading ? "animate-spin" : ""}`} />
          <span>{reloading ? "Đang tải lại..." : "Tải lại phiên bản mới nhất"}</span>
        </button>
        {onDismiss && (
          <button
            type="button"
            aria-label="Đóng cảnh báo xung đột"
            onClick={onDismiss}
            className="p-1.5 rounded-lg text-rose-600 hover:bg-rose-100 transition-colors"
          >
            <X className="size-4" />
          </button>
        )}
      </div>
    </div>
  );
}

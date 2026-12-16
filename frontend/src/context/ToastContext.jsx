import { createContext, useCallback, useContext, useState } from "react";
import { X } from "lucide-react";

const ToastContext = createContext(null);

const TONE_BORDER = {
  success: "border-emerald-200 bg-white text-slate-900",
  warning: "border-amber-200 bg-white text-slate-900",
  danger: "border-rose-200 bg-white text-slate-900",
  info: "border-sky-200 bg-white text-slate-900",
};

const TONE_DOT = {
  success: "bg-emerald-500",
  warning: "bg-amber-500",
  danger: "bg-rose-500",
  info: "bg-sky-500",
};

export function ToastProvider({ children }) {
  const [toasts, setToasts] = useState([]);

  const dismissToast = useCallback((id) => {
    setToasts((prev) => prev.filter((t) => t.id !== id));
  }, []);

  const showToast = useCallback((title, desc = "", tone = "info") => {
    const id = `${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;
    setToasts((prev) => [...prev.slice(-3), { id, title, desc, tone }]);
    setTimeout(() => {
      setToasts((prev) => prev.filter((t) => t.id !== id));
    }, 3800);
  }, []);

  return (
    <ToastContext.Provider value={{ showToast, dismissToast }}>
      {children}
      <div
        aria-live="polite"
        className="fixed top-5 right-5 z-[100] flex flex-col gap-2.5 max-w-sm w-[calc(100vw-2.5rem)] pointer-events-none"
      >
        {toasts.map((t) => (
          <div
            key={t.id}
            role="status"
            className={`toast-in pointer-events-auto rounded-xl border p-3.5 shadow-elevated flex items-start gap-3 ${
              TONE_BORDER[t.tone] || TONE_BORDER.info
            }`}
          >
            <span
              className={`size-2.5 rounded-full mt-1.5 shrink-0 ${
                TONE_DOT[t.tone] || TONE_DOT.info
              }`}
              aria-hidden="true"
            />
            <div className="flex-1 min-w-0">
              <div className="text-[13px] font-semibold leading-tight text-slate-900">
                {t.title}
              </div>
              {t.desc && (
                <div className="text-[12px] text-slate-500 mt-0.5 leading-snug">
                  {t.desc}
                </div>
              )}
            </div>
            <button
              type="button"
              onClick={() => dismissToast(t.id)}
              aria-label="Đóng thông báo"
              className="text-slate-400 hover:text-slate-700 p-0.5 rounded transition-colors"
            >
              <X className="size-3.5" aria-hidden="true" />
            </button>
          </div>
        ))}
      </div>
    </ToastContext.Provider>
  );
}

export function useToast() {
  const ctx = useContext(ToastContext);
  if (!ctx) {
    return { showToast: () => {}, dismissToast: () => {} };
  }
  return ctx;
}

import { useState } from "react";
import { ShieldAlert, ShieldCheck, UserCheck } from "lucide-react";

const EXCEPTION_TYPES = [
  { code: "LABOR_CONTRACT_ADDENDUM", label: "Gia hạn phụ lục HĐLĐ" },
  { code: "BANK_STATEMENT_GAP", label: "Ngoại lệ kỳ sao kê lương" },
  { code: "LOAN_APP_MINOR_DEFECT", label: "Lỗi hình thức Đơn vay" },
  { code: "STATUTORY_ID_CARD", label: "Miễn CCCD (bị chặn theo luật)" },
];

export default function GovernanceExceptionPanel({
  exceptions = [],
  currentUserId = "",
  saving = false,
  onCreate,
  onDecide,
}) {
  const [showForm, setShowForm] = useState(false);
  const [exceptionType, setExceptionType] = useState("LABOR_CONTRACT_ADDENDUM");
  const [justification, setJustification] = useState("");
  const [decisionComments, setDecisionComments] = useState({});

  const handleSubmit = async (e) => {
    e.preventDefault();
    if (!justification.trim() || saving) return;
    const ok = await onCreate?.({
      exceptionType,
      justification: justification.trim(),
    });
    if (ok !== false) {
      setJustification("");
      setShowForm(false);
    }
  };

  return (
    <div className="p-4 flex flex-col gap-3">
      <div className="flex items-center justify-between gap-2">
        <div>
          <h3 className="text-[13px] font-semibold text-slate-900 inline-flex items-center gap-1.5">
            <UserCheck className="size-4 text-sky-700" />
            <span>Duyệt ngoại lệ 2 cấp (Maker – Checker)</span>
          </h3>
          <p className="text-[11px] text-slate-500 mt-0.5">
            Cấp 1 (Maker) lập đề xuất · Cấp 2 (Checker khác người lập) phê duyệt · Cấm miễn CCCD bắt buộc.
          </p>
        </div>
        <button
          type="button"
          onClick={() => setShowForm((v) => !v)}
          className="px-2.5 py-1.5 rounded-lg border border-slate-200 bg-slate-50 hover:bg-slate-100 text-[11px] font-semibold text-slate-700 shrink-0"
        >
          {showForm ? "Đóng" : "+ Đề xuất ngoại lệ"}
        </button>
      </div>

      {showForm && (
        <form
          onSubmit={handleSubmit}
          className="rounded-xl border border-sky-200 bg-sky-50/40 p-3 flex flex-col gap-2"
        >
          <select
            value={exceptionType}
            onChange={(e) => setExceptionType(e.target.value)}
            className="h-8 px-2.5 rounded-lg border border-slate-200 bg-white text-[12px] text-slate-800"
          >
            {EXCEPTION_TYPES.map((t) => (
              <option key={t.code} value={t.code}>
                {t.label}
              </option>
            ))}
          </select>
          <textarea
            rows={2}
            required
            value={justification}
            onChange={(e) => setJustification(e.target.value)}
            placeholder="Nhập căn cứ, lý do và phạm vi đề xuất ngoại lệ..."
            className="p-2.5 rounded-lg border border-slate-200 bg-white text-[12px] text-slate-800 resize-none"
          />
          <div className="flex justify-end">
            <button
              type="submit"
              disabled={saving}
              className="px-3 py-1.5 rounded-lg bg-sky-700 hover:bg-sky-800 text-white text-[11px] font-semibold disabled:opacity-50"
            >
              {saving ? "Đang gửi..." : "Gửi đề xuất (Cấp 1 - Maker)"}
            </button>
          </div>
        </form>
      )}

      {exceptions.length === 0 ? (
        <div className="rounded-xl border border-dashed border-slate-200 p-4 text-center text-[11px] text-slate-500">
          Chưa có đề xuất ngoại lệ nào cho hồ sơ này.
        </div>
      ) : (
        <div className="flex flex-col gap-2.5">
          {exceptions.map((ex) => {
            const makerId = ex.makerUserId || ex.requestedBy || "";
            const checkerId = ex.checkerUserId || ex.approvedBy || "";
            const isPending =
              ex.status === "PENDING_APPROVAL" || ex.status === "PENDING";
            const isSelf =
              currentUserId &&
              makerId &&
              currentUserId.toLowerCase() === makerId.toLowerCase();

            return (
              <div
                key={ex.exceptionId}
                className="rounded-xl border border-slate-200 bg-white p-3 flex flex-col gap-2 text-[11px]"
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="font-semibold text-slate-900">
                    {ex.exceptionType || ex.docType}
                  </span>
                  <span
                    className={`px-2 py-0.5 rounded-full text-[10px] font-semibold ${
                      ex.status === "APPROVED"
                        ? "bg-emerald-50 text-emerald-700"
                        : ex.status === "REJECTED" || ex.status === "EXPIRED"
                          ? "bg-rose-50 text-rose-700"
                          : "bg-amber-50 text-amber-700"
                    }`}
                  >
                    {ex.status}
                  </span>
                </div>

                <p className="text-slate-600">{ex.justification || ex.basis}</p>

                <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-[10px] text-slate-500">
                  <span>
                    Maker (Cấp 1): <strong>{makerId || "—"}</strong>
                  </span>
                  {checkerId && (
                    <span>
                      Checker (Cấp 2): <strong>{checkerId}</strong>
                    </span>
                  )}
                  {ex.snapshotSha256 && (
                    <span className="font-mono text-emerald-700">
                      Seal: {ex.snapshotSha256.slice(0, 10)}…
                    </span>
                  )}
                </div>

                {ex.checkerComment && (
                  <p className="text-[11px] bg-slate-50 rounded-md px-2 py-1 text-slate-700">
                    <strong>Ý kiến Checker:</strong> {ex.checkerComment}
                  </p>
                )}

                {isPending && (
                  <div className="pt-1.5 border-t border-slate-100 flex flex-col gap-1.5">
                    {isSelf ? (
                      <div className="inline-flex items-center gap-1.5 text-[10px] text-amber-700 bg-amber-50 rounded-md px-2 py-1">
                        <ShieldAlert className="size-3.5 shrink-0" />
                        <span>
                          Bạn là người lập (Maker) — cần tài khoản Checker khác phê duyệt (RFP REV-02).
                        </span>
                      </div>
                    ) : (
                      <>
                        <input
                          type="text"
                          value={decisionComments[ex.exceptionId] || ""}
                          onChange={(e) =>
                            setDecisionComments((prev) => ({
                              ...prev,
                              [ex.exceptionId]: e.target.value,
                            }))
                          }
                          placeholder="Ghi chú phê duyệt / từ chối của Checker..."
                          className="h-7 px-2 rounded-md border border-slate-200 text-[11px]"
                        />
                        <div className="flex items-center gap-1.5">
                          <button
                            type="button"
                            disabled={saving}
                            onClick={() =>
                              onDecide?.(ex.exceptionId, {
                                decision: "APPROVED",
                                comment:
                                  decisionComments[ex.exceptionId] ||
                                  "Checker phê duyệt ngoại lệ.",
                              })
                            }
                            className="inline-flex items-center gap-1 px-2.5 py-1 rounded-md bg-emerald-600 hover:bg-emerald-700 text-white text-[11px] font-semibold disabled:opacity-50"
                          >
                            <ShieldCheck className="size-3" />
                            <span>Phê duyệt (Cấp 2)</span>
                          </button>
                          <button
                            type="button"
                            disabled={saving}
                            onClick={() =>
                              onDecide?.(ex.exceptionId, {
                                decision: "REJECTED",
                                comment:
                                  decisionComments[ex.exceptionId] ||
                                  "Checker từ chối ngoại lệ.",
                              })
                            }
                            className="px-2.5 py-1 rounded-md bg-rose-50 hover:bg-rose-100 text-rose-700 text-[11px] font-semibold disabled:opacity-50"
                          >
                            Từ chối
                          </button>
                        </div>
                      </>
                    )}
                  </div>
                )}
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}

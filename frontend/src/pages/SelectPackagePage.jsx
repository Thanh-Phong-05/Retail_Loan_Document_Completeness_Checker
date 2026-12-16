import { useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";
import { ArrowRight, ChevronRight } from "lucide-react";
import AppLayout from "../components/AppLayout";
import ProgressStepper from "../components/ProgressStepper";
import { PRODUCT_TYPES } from "../constants/statusCodes";
import { useAuth } from "../context/AuthContext";
import { useDossiers } from "../context/DossierContext";

const REQUIRED_SUMMARY = [
  "CCCD / CMND đủ 2 mặt rõ nét",
  "Hợp đồng lao động có mộc đỏ",
  "Sao kê lương 03 tháng liên tiếp",
  "Đơn đề nghị vay vốn đã ký tên",
];

function parseAmountMillions(amountStr) {
  const digits = String(amountStr || "").replace(/[^\d]/g, "");
  const num = Number(digits);
  if (!num) return 150;
  const millions = Math.round(num / 1000000);
  return Math.max(30, Math.min(500, millions));
}

function parseTermMonths(termStr) {
  const m = String(termStr || "").match(/(\d+)\s*tháng/i);
  const val = m ? Number(m[1]) : 24;
  return [12, 24, 36, 48, 60].includes(val) ? val : 24;
}

function formatVnd(millions) {
  return `${(millions * 1000000).toLocaleString("vi-VN")} VNĐ`;
}

function calcMonthlyPayment(millions, months) {
  const r = 0.105 / 12;
  const p = millions * 1000000;
  const m = Math.round(
    (p * r * Math.pow(1 + r, months)) / (Math.pow(1 + r, months) - 1)
  );
  return `${m.toLocaleString("vi-VN")} VNĐ/tháng`;
}

function generateAutoApplicationId() {
  const rand = String(Math.floor(100 + Math.random() * 900));
  return `APP-2026-${rand}`;
}

export default function SelectPackagePage() {
  const { user } = useAuth();
  const { draftLoan, setDraftLoan } = useDossiers();
  const navigate = useNavigate();

  const [applicationId] = useState(
    () => draftLoan.applicationId || generateAutoApplicationId()
  );
  const [applicantName, setApplicantName] = useState(
    draftLoan.applicantName || user?.fullName || ""
  );
  const [loanAmountM, setLoanAmountM] = useState(() =>
    parseAmountMillions(draftLoan.loanAmount)
  );
  const [loanTerm, setLoanTerm] = useState(() =>
    parseTermMonths(draftLoan.termAndBranch)
  );
  const [branch, setBranch] = useState("CN TP. Hồ Chí Minh");
  const [error, setError] = useState("");

  const formattedAmount = useMemo(() => formatVnd(loanAmountM), [loanAmountM]);
  const monthlyEstimate = useMemo(
    () => calcMonthlyPayment(loanAmountM, loanTerm),
    [loanAmountM, loanTerm]
  );

  const handleContinue = (e) => {
    e.preventDefault();
    if (!applicantName.trim()) {
      setError("Vui lòng nhập đầy đủ họ và tên người vay.");
      return;
    }

    setDraftLoan({
      applicationId,
      applicantName: applicantName.trim(),
      productType: PRODUCT_TYPES.UNSECURED_SALARIED_LOAN,
      loanAmount: formattedAmount,
      termAndBranch: `${loanTerm} tháng · ${branch}`,
    });

    navigate("/customer/upload");
  };

  return (
    <AppLayout>
      <div className="flex flex-col gap-6">
        {/* Heading */}
        <div>
          <nav className="flex items-center gap-1.5 text-[12px] text-slate-500 mb-1">
            <span>Hồ sơ vay</span>
            <ChevronRight className="size-3" aria-hidden="true" />
            <span className="text-slate-900 font-medium">Chọn gói vay</span>
          </nav>
          <h1 className="text-[24px] font-semibold tracking-tight text-slate-900">
            Chọn gói vay và ước tính khoản trả góp
          </h1>
          <p className="text-[13px] text-slate-600 mt-0.5">
            Tùy chỉnh số tiền và kỳ hạn vay phù hợp với nhu cầu của bạn
          </p>
        </div>

        <ProgressStepper currentStep={1} />

        <div className="grid grid-cols-1 xl:grid-cols-[1fr_340px] gap-6 items-start">
          {/* Left Form Card */}
          <form
            onSubmit={handleContinue}
            className="bg-white border border-slate-200 rounded-2xl p-6 shadow-card flex flex-col gap-5"
          >
            <div className="text-[15px] font-semibold text-slate-900">
              1. Sản phẩm vay tiêu dùng
            </div>

            {error && (
              <div
                role="alert"
                className="rounded-xl bg-rose-50 border border-rose-200 px-4 py-3 text-[12px] text-rose-700"
              >
                {error}
              </div>
            )}

            {/* Selected Active Package */}
            <div className="rounded-xl bg-sky-50/70 border-2 border-sky-700 p-5 flex flex-col gap-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="text-[15px] font-semibold text-slate-900 flex items-center gap-2">
                  <span className="size-4 rounded-full bg-sky-700 inline-flex items-center justify-center">
                    <span className="size-1.5 rounded-full bg-white" />
                  </span>
                  Vay tín chấp tiêu dùng theo lương
                </div>
                <span className="px-2.5 py-1 rounded-md bg-sky-700 text-white text-[11px] font-medium">
                  Gói đang chọn
                </span>
              </div>
              <div className="flex flex-wrap gap-2">
                <span className="px-2.5 py-1 rounded-lg bg-white border border-sky-200/80 text-[12px] font-medium text-sky-900">
                  Lãi suất từ 10.5%/năm
                </span>
                <span className="px-2.5 py-1 rounded-lg bg-white border border-sky-200/80 text-[12px] font-medium text-sky-900">
                  Hạn mức tới 500 triệu
                </span>
                <span className="px-2.5 py-1 rounded-lg bg-white border border-sky-200/80 text-[12px] font-medium text-sky-900">
                  Kỳ hạn 12 – 60 tháng
                </span>
              </div>
              <p className="text-[12px] text-slate-600">
                Không cần tài sản bảo đảm. Giải ngân nhanh khi hoàn tất đủ 4
                nhóm chứng từ cơ bản.
              </p>
            </div>

            {/* Loan Customizer */}
            <div className="text-[15px] font-semibold text-slate-900 pt-1">
              2. Thông tin khoản vay
            </div>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
              <div>
                <label
                  htmlFor="loan-amount-range"
                  className="text-[12px] font-medium text-slate-700"
                >
                  Số tiền đề nghị vay:{" "}
                  <span className="text-sky-800 font-semibold tabular-nums">
                    {formattedAmount}
                  </span>
                </label>
                <input
                  id="loan-amount-range"
                  type="range"
                  min={30}
                  max={500}
                  step={10}
                  value={loanAmountM}
                  onChange={(e) => setLoanAmountM(Number(e.target.value))}
                  className="w-full accent-sky-700 mt-2 cursor-pointer"
                />
                <div className="flex justify-between text-[11px] text-slate-500 tabular-nums">
                  <span>30 Tr</span>
                  <span>250 Tr</span>
                  <span>500 Tr</span>
                </div>
              </div>

              <div>
                <div className="text-[12px] font-medium text-slate-700">
                  Kỳ hạn vay:{" "}
                  <span className="text-sky-800 font-semibold tabular-nums">
                    {loanTerm} tháng
                  </span>
                </div>
                <div className="flex gap-2 mt-2">
                  {[12, 24, 36, 48, 60].map((m) => (
                    <button
                      key={m}
                      type="button"
                      onClick={() => setLoanTerm(m)}
                      className={`flex-1 py-1.5 rounded-lg text-[12px] font-medium border transition-colors tabular-nums ${
                        loanTerm === m
                          ? "bg-sky-700 text-white border-sky-700"
                          : "bg-white text-slate-700 border-slate-200 hover:bg-slate-50"
                      }`}
                    >
                      {m}T
                    </button>
                  ))}
                </div>
              </div>
            </div>

            {/* Applicant Name & Branch */}
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
              <div>
                <label
                  htmlFor="pkg-applicant-name"
                  className="text-[12px] font-medium text-slate-700"
                >
                  Họ và tên người vay <span className="text-sky-700">*</span>
                </label>
                <input
                  id="pkg-applicant-name"
                  value={applicantName}
                  onChange={(e) => setApplicantName(e.target.value)}
                  placeholder="Nguyễn Văn A"
                  className="mt-1.5 w-full h-10 rounded-xl border border-slate-300 px-3 text-[13px] font-medium text-slate-900 focus:border-sky-700 focus:outline-none"
                />
              </div>

              <div>
                <label
                  htmlFor="pkg-branch"
                  className="text-[12px] font-medium text-slate-700"
                >
                  Chi nhánh tiếp nhận
                </label>
                <select
                  id="pkg-branch"
                  value={branch}
                  onChange={(e) => setBranch(e.target.value)}
                  className="mt-1.5 w-full h-10 rounded-xl border border-slate-300 bg-white px-3 text-[13px] font-medium text-slate-900 focus:border-sky-700 focus:outline-none"
                >
                  <option value="CN TP. Hồ Chí Minh">CN TP. Hồ Chí Minh</option>
                  <option value="CN Hà Nội">CN Hà Nội</option>
                  <option value="CN Đà Nẵng">CN Đà Nẵng</option>
                </select>
              </div>
            </div>

            <div className="flex items-center justify-end pt-3 border-t border-slate-100">
              <button
                type="submit"
                className="px-5 py-2.5 rounded-xl bg-sky-700 hover:bg-sky-800 text-white text-[13px] font-semibold shadow-sm inline-flex items-center gap-2 transition-colors"
              >
                <span>Tiếp tục tải chứng từ</span>
                <ArrowRight className="size-4" aria-hidden="true" />
              </button>
            </div>
          </form>

          {/* Right Live Loan Estimate Card */}
          <div className="flex flex-col gap-4">
            <div className="rounded-xl bg-[#0F172A] text-white p-5 shadow-card flex flex-col gap-3">
              <div className="text-[12px] font-medium text-sky-300">
                Ước tính khoản vay trực tiếp
              </div>
              <div className="text-[26px] font-semibold tracking-tight tabular-nums">
                {formattedAmount}
              </div>
              <div className="rounded-lg bg-[#16233A] border border-[#1E334C] p-3.5">
                <div className="text-[12px] text-slate-300">
                  Trả góp dự kiến hàng tháng
                </div>
                <div className="text-[17px] font-semibold text-sky-300 mt-0.5 tabular-nums">
                  {monthlyEstimate}
                </div>
              </div>
              <div className="text-[12px] text-slate-300 leading-relaxed tabular-nums">
                Kỳ hạn {loanTerm} tháng · Lãi suất tham khảo 10.5%/năm ·{" "}
                {branch}.
              </div>
            </div>

            <div className="bg-white border border-slate-200 rounded-xl p-5 shadow-card flex flex-col gap-2.5">
              <div className="text-[13px] font-semibold text-slate-900">
                4 chứng từ cần chuẩn bị
              </div>
              {REQUIRED_SUMMARY.map((item, idx) => (
                <div
                  key={item}
                  className="text-[12px] text-slate-700 bg-slate-50 rounded-lg px-3 py-2 flex items-center gap-2"
                >
                  <span className="size-5 rounded-full bg-sky-100 text-sky-800 text-[11px] font-semibold flex items-center justify-center shrink-0 tabular-nums">
                    {idx + 1}
                  </span>
                  <span>{item}</span>
                </div>
              ))}
            </div>
          </div>
        </div>
      </div>
    </AppLayout>
  );
}

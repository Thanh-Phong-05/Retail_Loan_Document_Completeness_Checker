import { useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import {
  ArrowRight,
  CheckCircle2,
  Clock,
  CreditCard,
  KeyRound,
  Landmark,
  Phone,
  ScanLine,
  ShieldCheck,
  User,
} from "lucide-react";
import { useDossiers } from "../context/DossierContext";
import { useToast } from "../context/ToastContext";
import { registerCustomer } from "../services/dossierApi";

const REGISTER_BENEFITS = [
  {
    title: "Khởi tạo tài khoản trong 1 phút",
    desc: "Chỉ cần Số CCCD 12 số và Họ tên để mở tài khoản vay tiêu dùng trực tuyến.",
    icon: Clock,
  },
  {
    title: "Nộp hồ sơ và theo dõi tiến độ mọi lúc",
    desc: "Tải 4 nhóm giấy tờ trực tuyến, nhận thông báo ngay khi cần bổ sung chứng từ.",
    icon: ScanLine,
  },
  {
    title: "Bảo mật chuẩn ngân hàng số",
    desc: "Thông tin định danh và chứng từ của bạn được mã hóa và bảo vệ riêng biệt.",
    icon: ShieldCheck,
  },
];

export default function RegisterPage() {
  const { useMockApi } = useDossiers();
  const { showToast } = useToast();
  const navigate = useNavigate();

  const [identifier, setIdentifier] = useState("");
  const [fullName, setFullName] = useState("");
  const [phone, setPhone] = useState("");
  const [password, setPassword] = useState("");
  const [confirmPassword, setConfirmPassword] = useState("");
  const [showPassword, setShowPassword] = useState(false);
  const [agreed, setAgreed] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState("");

  const handleSubmit = async (e) => {
    e.preventDefault();
    setError("");

    const cleanId = identifier.trim();
    const cleanName = fullName.trim();
    const cleanPhone = phone.trim();

    if (!/^\d{9,12}$/.test(cleanId)) {
      setError("Số CCCD/CMND phải gồm 9 đến 12 chữ số.");
      return;
    }
    if (!cleanName) {
      setError("Vui lòng nhập Họ và tên đầy đủ (có dấu).");
      return;
    }
    if (cleanPhone && !/^0\d{8,10}$/.test(cleanPhone)) {
      setError("Số điện thoại không hợp lệ (bắt đầu bằng 0, gồm 9–11 chữ số).");
      return;
    }
    if (password.length < 6) {
      setError("Mật khẩu phải có ít nhất 6 ký tự.");
      return;
    }
    if (password !== confirmPassword) {
      setError("Mật khẩu xác nhận không khớp.");
      return;
    }
    if (!agreed) {
      setError("Vui lòng đồng ý với điều khoản bảo mật thông tin khách hàng.");
      return;
    }

    setSubmitting(true);
    try {
      if (!useMockApi) {
        await registerCustomer({
          identifier: cleanId,
          fullName: cleanName,
          phone: cleanPhone,
          password,
        });
      }

      showToast(
        "Đăng ký tài khoản thành công",
        `Bạn có thể đăng nhập ngay bằng số CCCD ${cleanId}.`,
        "success"
      );
      navigate(
        `/login?cccd=${encodeURIComponent(cleanId)}&name=${encodeURIComponent(
          cleanName
        )}`
      );
    } catch (err) {
      const detail =
        err?.response?.data?.detail ||
        err?.response?.data?.message ||
        "Không thể đăng ký tài khoản lúc này. Vui lòng thử lại.";
      setError(detail);
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="min-h-screen flex flex-col lg:flex-row">
      {/* Left Brand Panel */}
      <aside className="hero-mesh lg:w-[540px] shrink-0 text-white p-8 lg:p-14 flex flex-col justify-between gap-10 relative overflow-hidden">
        <div className="flex flex-col gap-9 relative z-10">
          <div className="flex items-center gap-3">
            <div className="size-10 rounded-lg bg-sky-700 flex items-center justify-center">
              <Landmark className="size-5 text-white" aria-hidden="true" />
            </div>
            <div>
              <div className="text-[22px] font-semibold tracking-tight leading-none">
                meridian
              </div>
              <div className="text-[12px] text-slate-300 mt-0.5">
                Ngân hàng số · Vay tiêu dùng trực tuyến
              </div>
            </div>
          </div>

          <div className="flex flex-col gap-4">
            <div className="inline-flex items-center gap-2 rounded-full bg-slate-900/80 border border-slate-700 px-3.5 py-1.5 w-fit">
              <CheckCircle2
                className="size-3.5 text-emerald-400"
                aria-hidden="true"
              />
              <span className="text-[12px] font-medium text-slate-200">
                Mở tài khoản vay cá nhân miễn phí
              </span>
            </div>
            <h1 className="text-[28px] lg:text-[32px] font-semibold leading-[1.25] tracking-tight">
              Tạo tài khoản Khách hàng Meridian Bank
            </h1>
            <p className="text-[14px] leading-relaxed text-slate-300">
              Đăng ký một lần để lựa chọn gói vay tín chấp theo lương, nộp chứng
              từ trực tuyến và nhận phản hồi tình trạng hồ sơ minh bạch.
            </p>
          </div>

          <div className="flex flex-col gap-3.5">
            {REGISTER_BENEFITS.map((item) => {
              const Icon = item.icon;
              return (
                <div
                  key={item.title}
                  className="rounded-xl bg-slate-900/60 border border-slate-800 p-4 flex items-start gap-3.5"
                >
                  <div className="size-10 rounded-lg bg-sky-900/50 border border-sky-800/60 flex items-center justify-center shrink-0">
                    <Icon className="size-5 text-sky-300" aria-hidden="true" />
                  </div>
                  <div className="flex-1 min-w-0">
                    <div className="text-[13px] font-semibold text-white">
                      {item.title}
                    </div>
                    <p className="text-[12px] text-slate-300 mt-1 leading-relaxed">
                      {item.desc}
                    </p>
                  </div>
                </div>
              );
            })}
          </div>
        </div>

        <div className="flex items-center justify-between text-[12px] text-slate-300 pt-4 border-t border-slate-800/80">
          <span className="inline-flex items-center gap-2">
            <span className="size-2 rounded-full bg-emerald-400" />
            Hotline Khách hàng: 1900 1234 (24/7)
          </span>
          <span className="text-slate-300">Meridian Bank</span>
        </div>
      </aside>

      {/* Right Registration Form */}
      <main className="flex-1 flex flex-col items-center justify-center px-6 py-10 gap-5 bg-[#F4F7FB]">
        <div className="w-full max-w-[480px] bg-white border border-slate-200 rounded-2xl p-8 sm:p-9 shadow-card flex flex-col gap-5">
          <div>
            <h2 className="text-[24px] font-semibold tracking-tight text-slate-900">
              Đăng ký tài khoản Khách hàng
            </h2>
            <p className="text-[13px] text-slate-600 mt-1">
              Điền thông tin cá nhân khớp với CCCD để bắt đầu nộp hồ sơ vay vốn.
            </p>
          </div>

          {error && (
            <div
              role="alert"
              className="rounded-xl bg-rose-50 border border-rose-200 px-3.5 py-2.5 text-[12px] text-rose-700 leading-relaxed"
            >
              {error}
            </div>
          )}

          <form onSubmit={handleSubmit} className="flex flex-col gap-3.5">
            <div>
              <label
                htmlFor="reg-cccd"
                className="text-[12px] font-medium text-slate-700"
              >
                Số CCCD / CMND <span className="text-sky-700">*</span>
              </label>
              <div className="mt-1.5 h-11 rounded-xl border border-slate-300 bg-white px-3.5 flex items-center gap-2.5 focus-within:border-sky-700 focus-within:ring-4 focus-within:ring-sky-700/10">
                <CreditCard
                  className="size-4 text-slate-500 shrink-0"
                  aria-hidden="true"
                />
                <input
                  id="reg-cccd"
                  autoComplete="username"
                  inputMode="numeric"
                  value={identifier}
                  onChange={(e) => setIdentifier(e.target.value)}
                  placeholder="Nhập số CCCD 12 số"
                  className="w-full text-[14px] font-medium text-slate-900 placeholder:text-slate-500 focus:outline-none tabular-nums"
                />
              </div>
            </div>

            <div>
              <label
                htmlFor="reg-name"
                className="text-[12px] font-medium text-slate-700"
              >
                Họ và tên (có dấu) <span className="text-sky-700">*</span>
              </label>
              <div className="mt-1.5 h-11 rounded-xl border border-slate-300 bg-white px-3.5 flex items-center gap-2.5 focus-within:border-sky-700 focus-within:ring-4 focus-within:ring-sky-700/10">
                <User
                  className="size-4 text-slate-500 shrink-0"
                  aria-hidden="true"
                />
                <input
                  id="reg-name"
                  autoComplete="name"
                  value={fullName}
                  onChange={(e) => setFullName(e.target.value)}
                  placeholder="VD: Nguyễn Văn B"
                  className="w-full text-[14px] font-medium text-slate-900 placeholder:text-slate-500 focus:outline-none"
                />
              </div>
            </div>

            <div>
              <label
                htmlFor="reg-phone"
                className="text-[12px] font-medium text-slate-700"
              >
                Số điện thoại liên hệ
              </label>
              <div className="mt-1.5 h-11 rounded-xl border border-slate-300 bg-white px-3.5 flex items-center gap-2.5 focus-within:border-sky-700 focus-within:ring-4 focus-within:ring-sky-700/10">
                <Phone
                  className="size-4 text-slate-500 shrink-0"
                  aria-hidden="true"
                />
                <input
                  id="reg-phone"
                  autoComplete="tel"
                  inputMode="tel"
                  value={phone}
                  onChange={(e) => setPhone(e.target.value)}
                  placeholder="VD: 0901234567"
                  className="w-full text-[14px] font-medium text-slate-900 placeholder:text-slate-500 focus:outline-none tabular-nums"
                />
              </div>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <div>
                <label
                  htmlFor="reg-pwd"
                  className="text-[12px] font-medium text-slate-700"
                >
                  Mật khẩu <span className="text-sky-700">*</span>
                </label>
                <div className="mt-1.5 h-11 rounded-xl border border-slate-300 bg-white px-3 flex items-center gap-2 focus-within:border-sky-700 focus-within:ring-4 focus-within:ring-sky-700/10">
                  <KeyRound
                    className="size-4 text-slate-500 shrink-0"
                    aria-hidden="true"
                  />
                  <input
                    id="reg-pwd"
                    autoComplete="new-password"
                    type={showPassword ? "text" : "password"}
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                    placeholder="Tối thiểu 6 ký tự"
                    className="w-full text-[13px] font-medium text-slate-900 placeholder:text-slate-500 focus:outline-none"
                  />
                </div>
              </div>

              <div>
                <label
                  htmlFor="reg-pwd-confirm"
                  className="text-[12px] font-medium text-slate-700"
                >
                  Xác nhận mật khẩu <span className="text-sky-700">*</span>
                </label>
                <div className="mt-1.5 h-11 rounded-xl border border-slate-300 bg-white px-3 flex items-center gap-2 focus-within:border-sky-700 focus-within:ring-4 focus-within:ring-sky-700/10">
                  <input
                    id="reg-pwd-confirm"
                    autoComplete="new-password"
                    type={showPassword ? "text" : "password"}
                    value={confirmPassword}
                    onChange={(e) => setConfirmPassword(e.target.value)}
                    placeholder="Nhập lại mật khẩu"
                    className="w-full text-[13px] font-medium text-slate-900 placeholder:text-slate-500 focus:outline-none"
                  />
                  <button
                    type="button"
                    onClick={() => setShowPassword((prev) => !prev)}
                    className="text-[12px] font-semibold text-sky-700 hover:underline shrink-0"
                  >
                    {showPassword ? "Ẩn" : "Hiện"}
                  </button>
                </div>
              </div>
            </div>

            <label className="inline-flex items-start gap-2 text-[12px] text-slate-700 cursor-pointer pt-1">
              <input
                type="checkbox"
                checked={agreed}
                onChange={(e) => setAgreed(e.target.checked)}
                className="accent-sky-700 rounded mt-0.5"
              />
              <span>
                Tôi xác nhận thông tin đăng ký là chính xác và đồng ý với chính
                sách bảo mật của Meridian Bank.
              </span>
            </label>

            <button
              type="submit"
              disabled={submitting}
              className="w-full h-12 mt-1 rounded-xl bg-sky-700 hover:bg-sky-800 disabled:opacity-60 text-white text-[14px] font-semibold shadow-sm flex items-center justify-center gap-2 transition-colors"
            >
              <span>{submitting ? "Đang tạo tài khoản..." : "Đăng ký tài khoản"}</span>
              <ArrowRight className="size-4" aria-hidden="true" />
            </button>
          </form>

          <div className="pt-3 border-t border-slate-100 flex items-center justify-between text-[12px]">
            <span className="text-slate-600">Bạn đã có tài khoản?</span>
            <Link
              to="/login"
              className="font-semibold text-sky-700 hover:underline"
            >
              Đăng nhập ngay →
            </Link>
          </div>
        </div>

        <div className="text-[12px] text-slate-600 text-center inline-flex items-center gap-1.5">
          <ShieldCheck className="size-3.5 text-sky-700" aria-hidden="true" />
          Thông tin cá nhân và chứng từ vay được bảo mật theo chuẩn ngân hàng số
          Meridian.
        </div>
      </main>
    </div>
  );
}

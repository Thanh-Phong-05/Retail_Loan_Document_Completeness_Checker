import { useEffect, useState } from "react";
import { Link, useNavigate, useSearchParams } from "react-router-dom";
import {
  ArrowRight,
  Clock,
  CreditCard,
  KeyRound,
  Landmark,
  ScanLine,
  ShieldCheck,
  User,
} from "lucide-react";
import { useAuth } from "../context/AuthContext";
import { useDossiers } from "../context/DossierContext";
import { useToast } from "../context/ToastContext";

const CUSTOMER_HIGHLIGHTS = [
  {
    title: "1. Chọn gói vay & Ước tính trả góp ngay",
    desc: "Tùy chỉnh hạn mức từ 30 – 500 triệu VNĐ, kỳ hạn 12 – 60 tháng minh bạch.",
    tag: "3 phút",
    icon: Clock,
  },
  {
    title: "2. Kiểm tra giấy tờ tự động trước khi gửi",
    desc: "Phát hiện sớm ảnh mờ, thiếu mặt sau CCCD hoặc thiếu kỳ sao kê lương.",
    tag: "Tự động",
    icon: ScanLine,
  },
  {
    title: "3. Bảo mật tuyệt đối thông tin cá nhân",
    desc: "Toàn bộ hồ sơ và chứng từ vay của bạn được mã hóa và lưu trữ an toàn.",
    tag: "Bảo mật",
    icon: ShieldCheck,
  },
];

export default function LoginPage() {
  const { loginAsCustomer, logout } = useAuth();
  const { useMockApi, refreshFromBackend } = useDossiers();
  const { showToast } = useToast();
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();

  const [identifier, setIdentifier] = useState(
      () => searchParams.get("cccd") || ""
  );
  const [customerName, setCustomerName] = useState(
      () => searchParams.get("name") || ""
  );
  const [password, setPassword] = useState("");
  const [showPassword, setShowPassword] = useState(false);
  const [remember, setRemember] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    if (searchParams.get("role") === "OFFICER") {
      navigate("/admin/login", { replace: true });
    }
  }, [searchParams, navigate]);

  const handleSubmit = async (e) => {
    e.preventDefault();
    setError("");
    const cleanId = identifier.trim();
    if (!cleanId) {
      setError("Vui lòng nhập Số CCCD hoặc Tài khoản khách hàng.");
      return;
    }
    if (["officer", "reviewer"].includes(cleanId.toLowerCase())) {
      setError(
          "Tài khoản Cán bộ nội bộ không thể đăng nhập tại Cổng Khách hàng. Vui lòng sử dụng Cổng Cán bộ Ngân hàng (/admin/login)."
      );
      return;
    }
    if (!customerName.trim()) {
      setError("Vui lòng nhập Họ và tên khách hàng (có dấu).");
      return;
    }
    if (!useMockApi && !password) {
      setError("Vui lòng nhập Mật khẩu đăng nhập.");
      return;
    }

    setSubmitting(true);
    try {
      loginAsCustomer(identifier, customerName, password, useMockApi);

      if (!useMockApi) {
        try {
          await refreshFromBackend();
        } catch (apiErr) {
          logout();
          if (apiErr?.response?.status === 401) {
            setError("Số CCCD hoặc mật khẩu chưa chính xác. Vui lòng thử lại.");
          } else {
            setError(
                "Hệ thống đang tạm gián đoạn kết nối. Vui lòng thử lại sau ít phút."
            );
          }
          return;
        }
      }

      showToast(
          "Đăng nhập thành công",
          `Xin chào ${customerName.trim()}`,
          "success"
      );
      navigate("/customer/select-package");
    } catch (err) {
      setError(err?.message || "Đăng nhập thất bại.");
    } finally {
      setSubmitting(false);
    }
  };

  return (
      <div className="min-h-screen flex flex-col lg:flex-row">
        {/* Left Customer-Focused Brand Panel */}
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
                <span className="size-2 rounded-full bg-emerald-400" />
                <span className="text-[12px] font-medium text-slate-200">
                Vay tín chấp theo lương · Lãi suất từ 10.5%/năm
              </span>
              </div>
              <h1 className="text-[28px] lg:text-[32px] font-semibold leading-[1.25] tracking-tight">
                Nộp hồ sơ vay trực tuyến &amp; Kiểm tra chứng từ tức thì
              </h1>
              <p className="text-[14px] leading-relaxed text-slate-300">
                Không cần chờ đợi tại quầy. Tải lên 4 nhóm giấy tờ cơ bản để hệ
                thống kiểm tra tự động tính đầy đủ và theo dõi tiến độ xét duyệt
                mọi lúc.
              </p>
            </div>

            <div className="flex flex-col gap-3.5">
              {CUSTOMER_HIGHLIGHTS.map((item) => {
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
                        <div className="flex items-center justify-between gap-2">
                          <div className="text-[13px] font-semibold text-white">
                            {item.title}
                          </div>
                          <span className="px-2 py-0.5 rounded-md text-[11px] font-medium bg-sky-900/70 text-sky-200 shrink-0">
                        {item.tag}
                      </span>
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

        {/* Right Customer Login Form */}
        <main className="flex-1 flex flex-col items-center justify-center px-6 py-10 gap-5 bg-[#F4F7FB]">
          <div className="w-full max-w-[460px] bg-white border border-slate-200 rounded-2xl p-8 sm:p-9 shadow-card flex flex-col gap-5">
            <div>
              <h2 className="text-[24px] font-semibold tracking-tight text-slate-900">
                Đăng nhập Khách hàng
              </h2>
              <p className="text-[13px] text-slate-600 mt-1">
                Đăng nhập bằng Số CCCD để chọn gói vay, tải chứng từ và theo dõi
                hồ sơ của bạn.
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

            <form onSubmit={handleSubmit} className="flex flex-col gap-4">
              <div className="flex flex-col gap-3.5">
                <div>
                  <label
                      htmlFor="cust-id"
                      className="text-[12px] font-medium text-slate-700"
                  >
                    Số CCCD / Tài khoản <span className="text-sky-700">*</span>
                  </label>
                  <div className="mt-1.5 h-11 rounded-xl border border-slate-300 bg-white px-3.5 flex items-center gap-2.5 focus-within:border-sky-700 focus-within:ring-4 focus-within:ring-sky-700/10">
                    <CreditCard
                        className="size-4 text-slate-500 shrink-0"
                        aria-hidden="true"
                    />
                    <input
                        id="cust-id"
                        autoComplete="username"
                        value={identifier}
                        onChange={(e) => setIdentifier(e.target.value)}
                        placeholder="Nhập số CCCD 12 số"
                        className="w-full text-[14px] font-medium text-slate-900 focus:outline-none tabular-nums"
                    />
                  </div>
                </div>

                <div>
                  <label
                      htmlFor="cust-name"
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
                        id="cust-name"
                        autoComplete="name"
                        value={customerName}
                        onChange={(e) => setCustomerName(e.target.value)}
                        placeholder="Nhập họ và tên có dấu"
                        className="w-full text-[14px] font-medium text-slate-900 focus:outline-none"
                    />
                  </div>
                </div>

                <div>
                  <label
                      htmlFor="cust-pwd"
                      className="text-[12px] font-medium text-slate-700"
                  >
                    Mật khẩu <span className="text-sky-700">*</span>
                  </label>
                  <div className="mt-1.5 h-11 rounded-xl border border-slate-300 bg-white px-3.5 flex items-center gap-2.5 focus-within:border-sky-700 focus-within:ring-4 focus-within:ring-sky-700/10">
                    <KeyRound
                        className="size-4 text-slate-500 shrink-0"
                        aria-hidden="true"
                    />
                    <input
                        id="cust-pwd"
                        autoComplete="current-password"
                        type={showPassword ? "text" : "password"}
                        value={password}
                        onChange={(e) => setPassword(e.target.value)}
                        placeholder="Nhập mật khẩu"
                        className="w-full text-[14px] font-medium text-slate-900 placeholder:text-slate-500 focus:outline-none"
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

              <div className="flex items-center justify-between text-[12px]">
                <label className="inline-flex items-center gap-2 text-slate-700 cursor-pointer">
                  <input
                      type="checkbox"
                      checked={remember}
                      onChange={(e) => setRemember(e.target.checked)}
                      className="accent-sky-700 rounded"
                  />
                  Ghi nhớ đăng nhập
                </label>
                <button
                    type="button"
                    onClick={() =>
                        showToast(
                            "Hỗ trợ quên mật khẩu",
                            "Vui lòng gọi tổng đài 1900 1234 để được cấp lại mật khẩu.",
                            "info"
                        )
                    }
                    className="font-semibold text-sky-700 hover:underline"
                >
                  Quên mật khẩu?
                </button>
              </div>

              <button
                  type="submit"
                  disabled={submitting}
                  className="w-full h-12 rounded-xl bg-sky-700 hover:bg-sky-800 disabled:opacity-60 text-white text-[14px] font-semibold shadow-sm flex items-center justify-center gap-2 transition-colors"
              >
                <span>{submitting ? "Đang đăng nhập..." : "Đăng nhập"}</span>
                <ArrowRight className="size-4" aria-hidden="true" />
              </button>
            </form>

            <div className="pt-3 border-t border-slate-100 flex items-center justify-between text-[12px]">
              <span className="text-slate-600">Chưa có tài khoản vay vốn?</span>
              <Link
                  to="/register"
                  className="font-semibold text-sky-700 hover:underline"
              >
                Đăng ký ngay →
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
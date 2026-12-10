import { useState } from "react";
import { useNavigate } from "react-router-dom";
import {
  ArrowRight,
  ClipboardCheck,
  FileSearch,
  KeyRound,
  Landmark,
  Shield,
  ShieldCheck,
} from "lucide-react";
import { DEMO_USERS, useAuth } from "../context/AuthContext";
import { useDossiers } from "../context/DossierContext";
import { useToast } from "../context/ToastContext";

const OPS_PILLARS = [
  {
    title: "Tiếp nhận và phân loại hồ sơ tập trung",
    desc: "Tự động kiểm tra đủ 4 nhóm chứng từ bắt buộc theo quy chuẩn tín dụng bán lẻ.",
    icon: ClipboardCheck,
  },
  {
    title: "Đối chiếu tài liệu gốc kèm dấu neo trang",
    desc: "Mở trực tiếp bản chụp PDF gốc tại đúng trang cần xác minh và phóng to/xoay trang.",
    icon: FileSearch,
  },
  {
    title: "Lưu vết kiểm toán mọi quyết định rà soát",
    desc: "Ghi nhận đầy đủ lịch sử yêu cầu bổ sung và xác nhận bàn giao sang thẩm định tín dụng.",
    icon: ShieldCheck,
  },
];

export default function AdminLoginPage() {
  const { loginAsOfficer, logout } = useAuth();
  const { useMockApi, refreshFromBackend } = useDossiers();
  const { showToast } = useToast();
  const navigate = useNavigate();

  const [username, setUsername] = useState(DEMO_USERS.OFFICER.identifier);
  const [password, setPassword] = useState("");
  const [showPassword, setShowPassword] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState("");

  const handleSubmit = async (e) => {
    e.preventDefault();
    setError("");
    const cleanUser = username.trim();
    if (!cleanUser) {
      setError("Vui lòng nhập Tài khoản nội bộ.");
      return;
    }
    if (
      cleanUser.toLowerCase() === "customer" ||
      /^\d{9,12}$/.test(cleanUser)
    ) {
      setError(
        "Tài khoản Khách hàng không có quyền truy cập Cổng Cán bộ Ngân hàng. Vui lòng đăng nhập tại Cổng Khách hàng (/login)."
      );
      return;
    }
    if (!useMockApi && !password) {
      setError("Vui lòng nhập Mật khẩu xác thực nội bộ.");
      return;
    }

    setSubmitting(true);
    try {
      loginAsOfficer(username, password, useMockApi);

      if (!useMockApi) {
        try {
          await refreshFromBackend();
        } catch (apiErr) {
          logout();
          if (apiErr?.response?.status === 401) {
            setError("Tài khoản hoặc mật khẩu nội bộ không chính xác.");
          } else {
            setError(
              "Hệ thống đang tạm gián đoạn kết nối. Vui lòng thử lại sau."
            );
          }
          return;
        }
      }

      showToast(
        "Đăng nhập thành công",
        `Xin chào ${username.trim()}`,
        "success"
      );
      navigate("/admin/dashboard");
    } catch (err) {
      setError(err?.message || "Xác thực thất bại.");
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="min-h-screen flex flex-col lg:flex-row bg-[#0B1220]">
      {/* Left Internal Banking Operations Panel */}
      <aside className="hero-mesh lg:w-[540px] shrink-0 text-white p-8 lg:p-14 flex flex-col justify-between gap-10 border-r border-slate-800/90">
        <div className="flex flex-col gap-9">
          <div className="flex items-center justify-between gap-3">
            <div className="flex items-center gap-3">
              <div className="size-10 rounded-lg bg-slate-800 border border-slate-700 flex items-center justify-center">
                <Landmark className="size-5 text-sky-300" aria-hidden="true" />
              </div>
              <div>
                <div className="text-[20px] font-semibold tracking-tight leading-none">
                  meridian <span className="text-sky-300 font-normal">ops</span>
                </div>
                <div className="text-[12px] text-slate-300 mt-0.5">
                  Cổng Tín dụng Nội bộ
                </div>
              </div>
            </div>
            <span className="px-2.5 py-1 rounded-md bg-amber-950/80 border border-amber-500/40 text-amber-200 text-[11px] font-mono font-semibold">
              Nội bộ
            </span>
          </div>

          <div className="flex flex-col gap-3.5">
            <h1 className="text-[26px] lg:text-[32px] font-semibold leading-[1.25] tracking-tight text-white">
              Hệ thống Thẩm định và Rà soát Hồ sơ Tín dụng
            </h1>
            <p className="text-[13px] leading-relaxed text-slate-300">
              Không gian làm việc chuyên dụng cho Cán bộ tín dụng: tiếp nhận
              hàng đợi hồ sơ, đối chiếu trực tiếp trên chứng từ gốc và xác nhận
              bàn giao phê duyệt.
            </p>
          </div>

          <div className="divide-y divide-slate-800/80 border-y border-slate-800/80">
            {OPS_PILLARS.map((item) => {
              const Icon = item.icon;
              return (
                <div key={item.title} className="py-4 flex items-start gap-3.5">
                  <div className="size-9 rounded-lg bg-slate-900 border border-slate-800 flex items-center justify-center shrink-0 mt-0.5">
                    <Icon className="size-4 text-sky-300" aria-hidden="true" />
                  </div>
                  <div>
                    <div className="text-[13px] font-semibold text-slate-100">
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

          <div className="border-l-2 border-amber-500 pl-3.5 py-1 text-[12px] text-amber-100 leading-relaxed">
            <strong className="text-amber-200">Lưu ý bảo mật nội bộ:</strong>{" "}
            Mọi phiên truy cập, lượt xem chứng từ và quyết định bàn giao đều
            được lưu vết phục vụ kiểm toán định kỳ.
          </div>
        </div>

        <div className="flex items-center justify-between text-[12px] text-slate-300 pt-4 border-t border-slate-800/80">
          <span>Meridian Bank · Khối Tín dụng Bán lẻ</span>
          <span className="font-mono text-slate-300">HCM-01</span>
        </div>
      </aside>

      {/* Right Internal Staff Login Workspace */}
      <main className="flex-1 flex flex-col items-center justify-center px-6 py-10 gap-5 bg-[#0F172A]">
        <div className="w-full max-w-[460px] bg-white border border-slate-200 rounded-2xl p-8 sm:p-9 shadow-elevated flex flex-col gap-5">
          <div>
            <h2 className="text-[24px] font-semibold tracking-tight text-slate-900">
              Đăng nhập Cán bộ Ngân hàng
            </h2>
            <p className="text-[13px] text-slate-600 mt-1">
              Sử dụng tài khoản nội bộ được cấp để truy cập hàng đợi hồ sơ và
              không gian rà soát.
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
                  htmlFor="admin-user"
                  className="text-[12px] font-medium text-slate-700"
                >
                  Tài khoản nội bộ <span className="text-sky-700">*</span>
                </label>
                <div className="mt-1.5 h-11 rounded-xl border border-slate-300 bg-white px-3.5 flex items-center gap-2.5 focus-within:border-slate-900 focus-within:ring-4 focus-within:ring-slate-900/10">
                  <Shield
                    className="size-4 text-slate-500 shrink-0"
                    aria-hidden="true"
                  />
                  <input
                    id="admin-user"
                    autoComplete="username"
                    value={username}
                    onChange={(e) => setUsername(e.target.value)}
                    placeholder="Nhập tên tài khoản"
                    className="w-full text-[14px] font-mono font-medium text-slate-900 placeholder:text-slate-500 focus:outline-none"
                  />
                </div>
              </div>

              <div>
                <label
                  htmlFor="admin-pwd"
                  className="text-[12px] font-medium text-slate-700"
                >
                  Mật khẩu <span className="text-sky-700">*</span>
                </label>
                <div className="mt-1.5 h-11 rounded-xl border border-slate-300 bg-white px-3.5 flex items-center gap-2.5 focus-within:border-slate-900 focus-within:ring-4 focus-within:ring-slate-900/10">
                  <KeyRound
                    className="size-4 text-slate-500 shrink-0"
                    aria-hidden="true"
                  />
                  <input
                    id="admin-pwd"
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

              <div>
                <div className="text-[12px] font-medium text-slate-700">
                  Đơn vị kinh doanh
                </div>
                <div className="mt-1.5 py-2 border-b border-slate-200 flex items-center justify-between text-[13px] text-slate-800">
                  <span className="font-medium truncate">
                    CN TP. Hồ Chí Minh — Trung tâm Tín dụng Bán lẻ
                  </span>
                  <span className="font-mono text-[12px] text-slate-600 shrink-0 ml-2">
                    HCM-01
                  </span>
                </div>
              </div>
            </div>

            <button
              type="submit"
              disabled={submitting}
              className="w-full h-12 rounded-xl bg-slate-900 hover:bg-slate-800 disabled:opacity-60 text-white text-[14px] font-semibold shadow-sm flex items-center justify-center gap-2 transition-colors"
            >
              <span>
                {submitting ? "Đang xác thực..." : "Đăng nhập hệ thống"}
              </span>
              <ArrowRight className="size-4" aria-hidden="true" />
            </button>
          </form>
        </div>

        <div className="text-[12px] text-slate-300 text-center">
          Cần cấp lại quyền truy cập nội bộ? Liên hệ IT Security Helpdesk (Ext.
          8800).
        </div>
      </main>
    </div>
  );
}

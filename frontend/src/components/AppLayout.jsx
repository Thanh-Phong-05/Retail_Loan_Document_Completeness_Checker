import { useEffect, useMemo, useState } from "react";
import { NavLink, useNavigate } from "react-router-dom";
import {
  ArrowUpRight,
  Bell,
  ChevronDown,
  ClipboardCheck,
  FolderOpen,
  Landmark,
  LogOut,
  Menu,
  PanelLeftClose,
  PanelLeftOpen,
  Search,
  Upload,
  X,
} from "lucide-react";
import { useAuth } from "../context/AuthContext";
import { useDossiers } from "../context/DossierContext";
import { useToast } from "../context/ToastContext";
import { CompletenessStatusBadge } from "./StatusBadge";

function formatCount(num) {
  return String(num);
}

export default function AppLayout({ children }) {
  const { user, logout } = useAuth();
  const { dossiers, useMockApi, syncError, refreshFromBackend } = useDossiers();
  const { showToast } = useToast();
  const navigate = useNavigate();

  const [sidebarCollapsed, setSidebarCollapsed] = useState(false);
  const [mobileNavOpen, setMobileNavOpen] = useState(false);
  const [menuOpen, setMenuOpen] = useState(false);
  const [notifOpen, setNotifOpen] = useState(false);
  const [seenNotifSig, setSeenNotifSig] = useState("");
  const [cmdOpen, setCmdOpen] = useState(false);
  const [cmdQuery, setCmdQuery] = useState("");

  const isCustomer = user?.role === "CUSTOMER";
  const roleLabel = {
    CUSTOMER: "Khách hàng",
    OFFICER: "Cán bộ tín dụng",
    REVIEWER: "Cán bộ rà soát",
    CHECKER: "Cán bộ kiểm soát",
  }[user?.role] || "Người dùng";

  const customerDossiers = useMemo(() => {
    const targetName = (user?.fullName || "").trim().toLowerCase();
    return dossiers.filter(
        (d) =>
            Boolean(targetName) &&
            d.applicantName?.trim().toLowerCase() === targetName
    );
  }, [dossiers, user?.fullName]);

  const queueCount = useMemo(
      () =>
          dossiers.filter(
              (d) => d.completenessStatus === "REVIEW_NEEDED"
          ).length,
      [dossiers]
  );

  const searchableDossiers = isCustomer ? customerDossiers : dossiers;

  const notifications = useMemo(() => {
    return searchableDossiers.slice(0, 4).map((d) => {
      if (d.completenessStatus === "INCOMPLETE") {
        return {
          id: d.applicationId,
          title: `Hồ sơ ${d.applicationId} cần bổ sung giấy tờ`,
          desc: isCustomer
              ? "Vui lòng tải lên chứng từ còn thiếu để tiếp tục xét duyệt."
              : `${d.applicantName} · Thiếu chứng từ bắt buộc.`,
          tone: "danger",
          time: `v${d.version || 1}`,
        };
      }
      if (d.completenessStatus === "REVIEW_NEEDED") {
        return {
          id: d.applicationId,
          title: isCustomer
              ? `Hồ sơ ${d.applicationId} đang được thẩm định`
              : `Cần rà soát hồ sơ ${d.applicationId}`,
          desc: isCustomer
              ? "Ngân hàng đang kiểm tra và đối chiếu chứng từ của bạn."
              : `${d.applicantName} · Cần đối chiếu trên tài liệu gốc.`,
          tone: "warning",
          time: `v${d.version || 1}`,
        };
      }
      return {
        id: d.applicationId,
        title: isCustomer
            ? `Hồ sơ ${d.applicationId} đã đầy đủ chứng từ`
            : `Hồ sơ ${d.applicationId} sẵn sàng phê duyệt`,
        desc: isCustomer
            ? "Hồ sơ của bạn đã đủ điều kiện chuyển sang bước phê duyệt khoản vay."
            : `${d.applicantName} · Đã đủ 4/4 nhóm chứng từ hợp lệ.`,
        tone: "success",
        time: `v${d.version || 1}`,
      };
    });
  }, [searchableDossiers, isCustomer]);

  const notifSignature = useMemo(
      () => notifications.map((n) => `${n.id}:${n.tone}:${n.time}`).join("|"),
      [notifications]
  );

  const unreadCount =
      seenNotifSig === notifSignature
          ? 0
          : notifications.filter((n) => n.tone !== "success").length;

  const cmdMatches = useMemo(() => {
    const q = cmdQuery.trim().toLowerCase();
    if (!q) return searchableDossiers.slice(0, 8);
    return searchableDossiers
        .filter(
            (d) =>
                (d.applicationId || "").toLowerCase().includes(q) ||
                (d.applicantName || "").toLowerCase().includes(q)
        )
        .slice(0, 8);
  }, [searchableDossiers, cmdQuery]);

  // Global keyboard shortcuts: Quick Search & Escape (Close overlays)
  useEffect(() => {
    const onKeyDown = (e) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        setCmdOpen((prev) => !prev);
        setCmdQuery("");
        setNotifOpen(false);
        setMenuOpen(false);
      } else if (e.key === "Escape") {
        setCmdOpen(false);
        setNotifOpen(false);
        setMenuOpen(false);
        setMobileNavOpen(false);
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, []);

  const navItems = isCustomer
      ? [
        {
          to: "/customer/select-package",
          label: "1. Chọn gói vay",
          icon: FolderOpen,
        },
        {
          to: "/customer/upload",
          label: "2. Tải chứng từ",
          icon: Upload,
        },
        {
          to: "/customer/my-dossiers",
          label: "Hồ sơ vay của tôi",
          icon: ClipboardCheck,
          badge: formatCount(customerDossiers.length),
        },
      ]
      : [
        {
          to: "/admin/dashboard",
          label: "Danh sách hồ sơ",
          icon: FolderOpen,
          badge: formatCount(dossiers.length),
        },
        {
          to: "/admin/upload",
          label: "Tải hồ sơ tại quầy",
          icon: Upload,
        },
        {
          to: "/admin/queue",
          label: "Hàng đợi xác minh",
          icon: ClipboardCheck,
          badge: formatCount(queueCount),
        },
      ];

  const handleLogout = () => {
    const wasOfficer = !isCustomer;
    setMenuOpen(false);
    setMobileNavOpen(false);
    logout();
    showToast("Đã đăng xuất", "Phiên làm việc đã được kết thúc.", "info");
    navigate(wasOfficer ? "/admin/login" : "/login");
  };

  const handleOpenDossier = (applicationId) => {
    setCmdOpen(false);
    setNotifOpen(false);
    if (isCustomer) {
      navigate("/customer/my-dossiers");
    } else {
      navigate(`/admin/review/${encodeURIComponent(applicationId)}`);
    }
  };

  return (
      <div className="min-h-screen flex bg-[#F4F7FB] text-[#0F172A]">
        {/* Mobile Drawer Backdrop */}
        {mobileNavOpen && (
            <div
                className="fixed inset-0 z-40 bg-slate-900/55 backdrop-blur-sm lg:hidden"
                onClick={() => setMobileNavOpen(false)}
            />
        )}

        {/* Collapsible Dark Navy Sidebar */}
        <aside
            className={`sidebar-transition ${
                sidebarCollapsed ? "lg:w-[76px]" : "w-[256px]"
            } shrink-0 bg-[#070E1D] text-white ${
                mobileNavOpen ? "fixed inset-y-0 left-0 z-50 flex" : "hidden lg:flex"
            } flex-col justify-between px-3 py-6 lg:sticky top-0 h-screen overflow-y-auto border-r border-slate-800/80 lg:z-30`}
        >
          <div className="flex flex-col gap-6">
            {/* Brand Logo + Collapse Toggle */}
            <div
                className={`flex items-center ${
                    sidebarCollapsed ? "justify-center" : "justify-between px-2"
                }`}
            >
              <button
                  type="button"
                  onClick={() => window.location.reload()}
                  title="Tải lại trang"
                  aria-label="Tải lại trang"
                  className="flex items-center gap-2.5 overflow-hidden text-left rounded-lg hover:opacity-90 transition-opacity"
              >
                <div className="size-9 rounded-lg bg-sky-700 flex items-center justify-center shrink-0">
                  <Landmark className="size-5 text-white" aria-hidden="true" />
                </div>
                {!sidebarCollapsed && (
                    <div>
                      <div className="text-[18px] font-semibold tracking-tight leading-none text-white">
                        meridian
                      </div>
                      <div className="text-[11px] font-medium text-slate-400 mt-1">
                        Digital Lending
                      </div>
                    </div>
                )}
              </button>

              {!sidebarCollapsed && (
                  <button
                      type="button"
                      onClick={() => setSidebarCollapsed(true)}
                      title="Thu gọn Sidebar (76px)"
                      aria-label="Thu gọn Sidebar"
                      className="hidden lg:inline-flex p-1.5 rounded-lg bg-[#16233A] hover:bg-[#1E334C] text-slate-400 hover:text-white transition-colors"
                  >
                    <PanelLeftClose className="size-4" aria-hidden="true" />
                  </button>
              )}

              {mobileNavOpen && (
                  <button
                      type="button"
                      onClick={() => setMobileNavOpen(false)}
                      aria-label="Đóng menu"
                      className="lg:hidden p-1.5 rounded-lg bg-[#16233A] text-slate-300"
                  >
                    <X className="size-4" aria-hidden="true" />
                  </button>
              )}
            </div>

            {sidebarCollapsed && (
                <button
                    type="button"
                    onClick={() => setSidebarCollapsed(false)}
                    title="Mở rộng Sidebar"
                    aria-label="Mở rộng Sidebar"
                    className="mx-auto p-2 rounded-lg bg-[#16233A] hover:bg-[#1E334C] text-sky-400 transition-colors"
                >
                  <PanelLeftOpen className="size-4" aria-hidden="true" />
                </button>
            )}

            {/* Navigation */}
            <nav className="flex flex-col gap-1" aria-label="Điều hướng chính">
              {!sidebarCollapsed && (
                  <div className="px-2.5 pb-1 text-[11px] font-medium text-slate-400">
                    {isCustomer ? "Khách hàng vay" : "Thẩm định tín dụng"}
                  </div>
              )}
              {navItems.map((item) => {
                const Icon = item.icon;
                return (
                    <NavLink
                        key={item.to}
                        to={item.to}
                        title={item.label}
                        onClick={() => setMobileNavOpen(false)}
                        className={({ isActive }) =>
                            `h-10 ${
                                sidebarCollapsed ? "justify-center px-0" : "px-3"
                            } rounded-lg flex items-center gap-3 transition-colors ${
                                isActive
                                    ? "bg-[#1E334C] text-white font-medium border border-sky-500/40"
                                    : "text-slate-300 hover:bg-[#16233A] hover:text-white border border-transparent"
                            }`
                        }
                    >
                      {({ isActive }) => (
                          <>
                            <Icon
                                className={`size-[18px] shrink-0 ${
                                    isActive ? "text-sky-300" : "text-slate-400"
                                }`}
                                aria-hidden="true"
                            />
                            {!sidebarCollapsed && (
                                <span className="text-[13px] flex-1 text-left truncate">
                          {item.label}
                        </span>
                            )}
                            {!sidebarCollapsed && item.badge && (
                                <span
                                    className={`text-[11px] font-mono tabular-nums ${
                                        isActive ? "text-sky-200 font-semibold" : "text-slate-400"
                                    }`}
                                >
                          {item.badge}
                        </span>
                            )}
                          </>
                      )}
                    </NavLink>
                );
              })}
            </nav>
          </div>

          {/* Bottom Support & Quick Role Switch */}
          <div className="flex flex-col gap-3 mt-6">
            {!sidebarCollapsed && (
                <div className="rounded-xl bg-[#16233A]/90 border border-[#1E334C] p-3.5 flex flex-col gap-2">
                  <div className="flex items-center gap-2 text-[12px] font-semibold text-white">
                    <span className="size-2 rounded-full bg-sky-400" />
                    Hỗ trợ Tín dụng 24/7
                  </div>
                  <p className="text-[11px] text-slate-400 leading-relaxed">
                    {isCustomer
                        ? "Tổng đài 1900 1234 · Tư vấn gói vay và hỗ trợ hồ sơ 24/7."
                        : "Hotline nội bộ 1900 1234 · Hỗ trợ đối chiếu chứng từ & xử lý SLA."}
                  </p>
                  <button
                      type="button"
                      onClick={() =>
                          showToast(
                              "Trung tâm Hỗ trợ Meridian",
                              "Tổng đài 1900 1234 (Nhánh 2) đã sẵn sàng kết nối.",
                              "info"
                          )
                      }
                      className="inline-flex items-center gap-1 text-[11px] font-semibold text-sky-400 hover:underline w-fit"
                  >
                    Liên hệ ngay <ArrowUpRight className="size-3" aria-hidden="true" />
                  </button>
                </div>
            )}
          </div>
        </aside>

        {/* Main Content Area */}
        <div className="flex-1 min-w-0 flex flex-col">
          {/* Top Header */}
          <header className="h-[72px] bg-white/95 backdrop-blur-md border-b border-slate-200 px-4 sm:px-6 lg:px-9 flex items-center justify-between gap-4 sticky top-0 z-20">
            <div className="flex items-center gap-3 min-w-0">
              <button
                  type="button"
                  onClick={() => setMobileNavOpen(true)}
                  aria-label="Mở menu điều hướng"
                  className="lg:hidden size-9 rounded-lg bg-slate-50 hover:bg-slate-100 border border-slate-200 flex items-center justify-center text-slate-700 shrink-0"
              >
                <Menu className="size-5" aria-hidden="true" />
              </button>
              <span className="text-[15px] font-semibold text-slate-900 truncate">
              {isCustomer
                  ? "Cổng Đăng ký Vay vốn Cá nhân"
                  : "Không gian Thẩm định Tín dụng Bán lẻ"}
            </span>
              <span className="hidden sm:inline-flex px-2.5 py-0.5 rounded-md text-[11px] font-medium bg-sky-50 text-sky-800 border border-sky-200/80 shrink-0">
              {roleLabel}
            </span>
            </div>

            <div className="flex items-center gap-2.5 sm:gap-3 shrink-0">
              {/* Quick Search Button — Officer only */}
              {!isCustomer && (
                  <button
                      type="button"
                      onClick={() => {
                        setCmdOpen(true);
                        setCmdQuery("");
                        setNotifOpen(false);
                        setMenuOpen(false);
                      }}
                      aria-label="Tìm nhanh mã hồ sơ"
                      className="hidden md:flex items-center gap-2 bg-slate-50 hover:bg-slate-100 border border-slate-200 rounded-lg px-3 py-1.5 text-[12px] text-slate-600 w-56 lg:w-64 transition-colors"
                  >
                    <Search className="size-3.5 text-slate-500 shrink-0" aria-hidden="true" />
                    <span className="flex-1 text-left truncate">
                  Tìm nhanh mã hồ sơ
                </span>
                  </button>
              )}

              {/* Notification Bell + Popover */}
              <div className="relative">
                <button
                    type="button"
                    onClick={() => {
                      setNotifOpen((prev) => {
                        const next = !prev;
                        if (next) {
                          setSeenNotifSig(notifSignature);
                        }
                        return next;
                      });
                      setMenuOpen(false);
                    }}
                    aria-label="Thông báo hệ thống"
                    aria-expanded={notifOpen}
                    className="size-9 rounded-lg bg-slate-50 hover:bg-slate-100 border border-slate-200 flex items-center justify-center relative text-slate-600 transition-colors"
                >
                  <Bell className="size-[18px]" aria-hidden="true" />
                  {unreadCount > 0 && (
                      <span className="absolute -top-1 -right-1 size-4 rounded-full bg-rose-500 text-white text-[9px] font-bold flex items-center justify-center tabular-nums">
                    {unreadCount}
                  </span>
                  )}
                </button>

                {notifOpen && (
                    <div className="toast-in absolute right-0 mt-2 w-80 bg-white border border-slate-200 rounded-2xl shadow-elevated overflow-hidden z-50">
                      <div className="px-4 py-3 border-b border-slate-100 flex items-center justify-between">
                    <span className="text-[13px] font-semibold text-slate-900">
                      Thông báo hệ thống
                    </span>
                        <button
                            type="button"
                            onClick={() => setNotifOpen(false)}
                            className="text-[11px] font-semibold text-slate-500 hover:text-slate-800"
                        >
                          Đóng
                        </button>
                      </div>
                      <div className="divide-y divide-slate-100 max-h-80 overflow-y-auto">
                        {notifications.length === 0 ? (
                            <div className="px-4 py-6 text-center text-[12px] text-slate-500">
                              Chưa có thông báo mới.
                            </div>
                        ) : (
                            notifications.map((n) => (
                                <button
                                    key={n.id}
                                    type="button"
                                    onClick={() => handleOpenDossier(n.id)}
                                    className="w-full text-left px-4 py-3 hover:bg-slate-50 transition-colors"
                                >
                                  <div className="flex items-center justify-between gap-2">
                            <span className="text-[12px] font-semibold text-slate-900 truncate">
                              {n.title}
                            </span>
                                    <span className="text-[10px] font-mono text-slate-400 shrink-0">
                              {n.time}
                            </span>
                                  </div>
                                  <p className="text-[11px] text-slate-500 mt-0.5 leading-snug">
                                    {n.desc}
                                  </p>
                                </button>
                            ))
                        )}
                      </div>
                    </div>
                )}
              </div>

              {/* User Profile Dropdown */}
              <div className="relative">
                <button
                    type="button"
                    onClick={() => {
                      setMenuOpen((prev) => !prev);
                      setNotifOpen(false);
                    }}
                    aria-expanded={menuOpen}
                    className="flex items-center gap-2.5 pl-1.5 pr-2.5 py-1 rounded-full bg-slate-50 hover:bg-slate-100 border border-slate-200 transition-colors"
                >
                  <div className="size-8 rounded-full bg-sky-700 text-white text-[11px] font-semibold flex items-center justify-center shrink-0">
                    {user?.initials || "MB"}
                  </div>
                  <div className="text-left leading-tight hidden sm:block">
                    <div className="text-[12px] font-semibold text-slate-900">
                      {user?.fullName || "Người dùng"}
                    </div>
                    <div className="text-[10px] text-slate-500">
                      {user?.identifier || user?.subtitle}
                    </div>
                  </div>
                  <ChevronDown
                      className="size-3.5 text-slate-400 hidden sm:block"
                      aria-hidden="true"
                  />
                </button>

                {menuOpen && (
                    <div className="toast-in absolute right-0 mt-2 w-64 bg-white border border-slate-200 rounded-2xl shadow-elevated overflow-hidden z-50 py-1.5">
                      <div className="px-4 py-2.5 border-b border-slate-100">
                        <div className="text-[12px] font-semibold text-slate-900">
                          {user?.fullName}
                        </div>
                        <div className="text-[11px] font-mono text-slate-500 mt-0.5">
                          {user?.identifier} · {user?.branch || "CN TP.HCM"}
                        </div>
                      </div>

                      <button
                          type="button"
                          onClick={handleLogout}
                          className="w-full px-4 py-2.5 text-left text-[12px] font-semibold text-rose-600 hover:bg-rose-50 flex items-center gap-2.5"
                      >
                        <LogOut className="size-4" aria-hidden="true" />
                        Đăng xuất
                      </button>
                    </div>
                )}
              </div>
            </div>
          </header>

          {/* Backend Sync Error Banner (if any) */}
          {syncError && !useMockApi && (
              <div className="bg-amber-50 border-b border-amber-200 px-6 py-2.5 text-[12px] text-amber-900 flex flex-wrap items-center justify-between gap-2">
            <span>
              <strong>Cảnh báo kết nối Backend:</strong> {syncError}
            </span>
                <button
                    type="button"
                    onClick={() => refreshFromBackend().catch(() => {})}
                    className="px-2.5 py-1 rounded-lg bg-white border border-amber-300 text-amber-800 font-semibold hover:bg-amber-100"
                >
                  Thử kết nối lại
                </button>
              </div>
          )}

          {/* Main Workspace Canvas */}
          <main className="flex-1 px-4 sm:px-6 lg:px-9 py-7 max-w-[1520px] w-full mx-auto">
            {children}
          </main>
        </div>

        {/* Quick Command Palette */}
        {cmdOpen && (
            <div
                role="dialog"
                aria-modal="true"
                aria-label="Tìm nhanh hồ sơ"
                className="fixed inset-0 z-[95] bg-slate-900/55 backdrop-blur-sm flex items-start justify-center pt-[12vh] p-4"
                onClick={() => setCmdOpen(false)}
            >
              <div
                  className="toast-in w-full max-w-[540px] bg-white rounded-2xl shadow-elevated border border-slate-200 overflow-hidden"
                  onClick={(e) => e.stopPropagation()}
              >
                <div className="px-4 py-3 border-b border-slate-200 flex items-center gap-2.5">
                  <Search className="size-4 text-slate-400 shrink-0" aria-hidden="true" />
                  <input
                      autoFocus
                      value={cmdQuery}
                      onChange={(e) => setCmdQuery(e.target.value)}
                      placeholder="Nhập mã hồ sơ (APP-2026-001) hoặc tên người vay..."
                      className="w-full text-[14px] text-slate-900 focus:outline-none"
                  />
                  <kbd className="px-1.5 py-0.5 text-[10px] font-mono bg-slate-100 border border-slate-200 rounded text-slate-500">
                    ESC
                  </kbd>
                </div>
                <div className="max-h-[340px] overflow-y-auto divide-y divide-slate-100">
                  {cmdMatches.length === 0 ? (
                      <div className="p-6 text-center text-[13px] text-slate-500">
                        Không tìm thấy hồ sơ khớp với{" "}
                        <strong className="text-slate-800">"{cmdQuery}"</strong>
                      </div>
                  ) : (
                      cmdMatches.map((d) => (
                          <button
                              key={d.applicationId}
                              type="button"
                              onClick={() => handleOpenDossier(d.applicationId)}
                              className="w-full text-left px-4 py-3 hover:bg-sky-50/70 transition-colors flex items-center justify-between gap-3"
                          >
                            <div className="min-w-0">
                              <div className="flex items-center gap-2">
                        <span className="font-mono text-[13px] font-bold text-sky-700">
                          {d.applicationId}
                        </span>
                                <span className="text-[13px] font-semibold text-slate-900 truncate">
                          {d.applicantName}
                        </span>
                              </div>
                              <div className="text-[11px] text-slate-500 truncate mt-0.5">
                                Phiên bản v{d.version || 1} ·{" "}
                                {d.loanProduct || "Vay tín chấp tiêu dùng"}
                              </div>
                            </div>
                            <CompletenessStatusBadge status={d.completenessStatus} role={user?.role} />
                          </button>
                      ))
                  )}
                </div>
                <div className="px-4 py-2.5 bg-slate-50 border-t border-slate-200 flex items-center justify-between text-[11px] text-slate-500">
                  <span>Nhấn vào hồ sơ để mở trực tiếp</span>
                </div>
              </div>
            </div>
        )}
      </div>
  );
}
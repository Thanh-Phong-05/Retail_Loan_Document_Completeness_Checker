// Request credentials live in memory and current-tab sessionStorage so page reload keeps the active session.
// They are automatically cleared when the tab closes or when clearApiCredentials() is called.
const AUTH_SESSION_KEY = "meridian_api_auth_session_v1";

function readSessionAuthorization() {
  try {
    return globalThis.sessionStorage?.getItem(AUTH_SESSION_KEY) || undefined;
  } catch {
    return undefined;
  }
}

let authorization = readSessionAuthorization();

export function clearApiCredentials() {
  authorization = undefined;
  try {
    globalThis.sessionStorage?.removeItem(AUTH_SESSION_KEY);
  } catch {
    // Ignore storage access errors
  }
}

export function hasApiCredentials() {
  if (!authorization) {
    authorization = readSessionAuthorization();
  }
  return Boolean(authorization);
}

export function setApiCredentials(username, password) {
  clearApiCredentials();
  if (typeof username !== "string" || !username.trim() || /[:\r\n]/.test(username)
      || typeof password !== "string" || !password) {
    throw new Error("Vui lòng nhập tài khoản và mật khẩu hợp lệ.");
  }
  const bytes = new TextEncoder().encode(`${username.trim()}:${password}`);
  authorization = `Basic ${btoa(String.fromCharCode(...bytes))}`;
  try {
    globalThis.sessionStorage?.setItem(AUTH_SESSION_KEY, authorization);
  } catch {
    // Ignore storage quota/access errors
  }
}

export function applyApiCredentials(config, trustedBaseUrl, pageOrigin = globalThis.location?.origin) {
  // Duy's dev client uses a same-origin Vite proxy (empty baseURL).
  const trusted = new URL(trustedBaseUrl || "/", pageOrigin);
  const requestBase = new URL(config.baseURL || trusted.href, pageOrigin);
  const destination = new URL(config.url || "", requestBase);
  if (destination.origin !== trusted.origin) {
    throw new Error("Không gửi yêu cầu xác thực đến máy chủ ngoài API đã cấu hình.");
  }
  if (authorization) {
    config.headers.set("Authorization", authorization);
  }
  return config;
}

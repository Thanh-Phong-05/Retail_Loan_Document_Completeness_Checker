// Request credentials live only in this page's memory. UI role/name is not an access grant.
let authorization;

export function clearApiCredentials() {
  authorization = undefined;
}

export function hasApiCredentials() {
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

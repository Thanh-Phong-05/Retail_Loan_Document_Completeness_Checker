import { createContext, useContext, useState } from "react";
import { clearApiCredentials, setApiCredentials } from "../services/apiAuthentication";

const STORAGE_KEY = "meridian_mock_auth_user_v1";

export const DEMO_USERS = {
  CUSTOMER: {
    role: "CUSTOMER",
    fullName: "Nguyễn Văn A",
    initials: "VA",
    subtitle: "Khách hàng vay",
    identifier: "079099001234",
    branch: "TP. Hồ Chí Minh",
  },
  OFFICER: {
    role: "OFFICER",
    fullName: "Alex Morgan",
    initials: "AM",
    subtitle: "Loan officer",
    identifier: "officer",
    branch: "CN TP. Hồ Chí Minh",
  },
};

const AuthContext = createContext(null);

function readStoredUser() {
  // A stored demo profile cannot restore the in-memory Basic credentials.
  if (import.meta.env.VITE_USE_MOCK_API !== "true") return null;
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    return raw ? JSON.parse(raw) : null;
  } catch {
    return null;
  }
}

export function AuthProvider({ children }) {
  const [user, setUser] = useState(() => readStoredUser());

  const persistUser = (nextUser) => {
    setUser(nextUser);
    try {
      if (nextUser) {
        localStorage.setItem(STORAGE_KEY, JSON.stringify(nextUser));
      } else {
        localStorage.removeItem(STORAGE_KEY);
      }
    } catch {
      // Ignore storage quota errors
    }
  };

  const computeInitials = (name, fallback = "KH") => {
    const parts = (name || "").trim().split(/\s+/).filter(Boolean);
    if (parts.length === 0) return fallback;
    if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
    return (parts[parts.length - 2][0] + parts[parts.length - 1][0]).toUpperCase();
  };

  const loginAsCustomer = (
    identifier = DEMO_USERS.CUSTOMER.identifier,
    fullName = DEMO_USERS.CUSTOMER.fullName,
    password,
    isMockMode = import.meta.env.VITE_USE_MOCK_API === "true"
  ) => {
    clearApiCredentials();
    if (!isMockMode) {
      setApiCredentials(identifier, password);
    }
    const cleanName = fullName?.trim() || DEMO_USERS.CUSTOMER.fullName;
    const next = {
      ...DEMO_USERS.CUSTOMER,
      fullName: cleanName,
      initials: computeInitials(cleanName, "KH"),
      identifier: identifier?.trim() || DEMO_USERS.CUSTOMER.identifier,
    };
    persistUser(next);
    return next;
  };

  const loginAsOfficer = (
    identifier = DEMO_USERS.OFFICER.identifier,
    password,
    isMockMode = import.meta.env.VITE_USE_MOCK_API === "true"
  ) => {
    clearApiCredentials();
    if (!isMockMode) {
      setApiCredentials(identifier, password);
    }
    const next = {
      ...DEMO_USERS.OFFICER,
      identifier: identifier?.trim() || DEMO_USERS.OFFICER.identifier,
    };
    persistUser(next);
    return next;
  };

  const switchRole = (
    isMockMode = import.meta.env.VITE_USE_MOCK_API === "true"
  ) => {
    if (!isMockMode) {
      clearApiCredentials();
      persistUser(null);
      return null;
    }
    if (!user || user.role === "OFFICER") {
      return loginAsCustomer(
        DEMO_USERS.CUSTOMER.identifier,
        DEMO_USERS.CUSTOMER.fullName,
        undefined,
        true
      );
    }
    return loginAsOfficer(DEMO_USERS.OFFICER.identifier, undefined, true);
  };

  const logout = () => {
    clearApiCredentials();
    persistUser(null);
  };

  return (
    <AuthContext.Provider
      value={{
        user,
        isAuthenticated: Boolean(user),
        loginAsCustomer,
        loginAsOfficer,
        switchRole,
        logout,
      }}
    >
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error("useAuth must be used inside AuthProvider");
  }
  return ctx;
}

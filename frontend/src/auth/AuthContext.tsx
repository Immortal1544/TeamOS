import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { authApi, type AuthenticatedUser, type CsrfInfo, type LoginCredentials } from "../api/auth";
import { getErrorMessage, setUnauthorizedHandler } from "../api/client";

interface AuthContextValue {
  user: AuthenticatedUser | null;
  csrf: CsrfInfo | null;
  status: "loading" | "authenticated" | "unauthenticated";
  error: string | null;
  login(credentials: LoginCredentials): Promise<void>;
  logout(): Promise<void>;
  clearError(): void;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<AuthenticatedUser | null>(null);
  const [csrf, setCsrf] = useState<CsrfInfo | null>(null);
  const [status, setStatus] = useState<AuthContextValue["status"]>("loading");
  const [error, setError] = useState<string | null>(null);

  const expireSession = useCallback(() => {
    setUser(null);
    setCsrf(null);
    setStatus("unauthenticated");
  }, []);

  useEffect(() => {
    setUnauthorizedHandler(expireSession);
    let active = true;
    void authApi.currentUser()
      .then(async (currentUser) => {
        const csrfInfo = await authApi.csrf();
        if (active) {
          setUser(currentUser);
          setCsrf(csrfInfo);
          setStatus("authenticated");
        }
      })
      .catch((cause: unknown) => {
        if (!active) return;
        if ((cause as { response?: { status?: number } }).response?.status === 401) {
          expireSession();
        } else {
          setError(getErrorMessage(cause));
          setStatus("unauthenticated");
        }
      });
    return () => {
      active = false;
      setUnauthorizedHandler(undefined);
    };
  }, [expireSession]);

  const login = useCallback(async (credentials: LoginCredentials) => {
    setError(null);
    try {
      const initialCsrf = await authApi.csrf();
      const loggedInUser = await authApi.login(credentials, initialCsrf);
      const refreshedCsrf = await authApi.csrf();
      setUser(loggedInUser);
      setCsrf(refreshedCsrf);
      setStatus("authenticated");
    } catch (cause) {
      setError(getErrorMessage(cause));
      throw cause;
    }
  }, []);

  const logout = useCallback(async () => {
    setError(null);
    // The app-level loading state keeps protected content out of view while
    // the server is deciding whether the session has been invalidated.
    setStatus("loading");
    try {
      let currentCsrf = csrf ?? await authApi.csrf();
      try {
        await authApi.logout(currentCsrf);
      } catch (cause) {
        const statusCode = (cause as { response?: { status?: number } }).response?.status;
        if (statusCode !== 403) throw cause;

        // A 403 on logout commonly means the session's CSRF token is stale.
        // Refresh once and retry; do not loop or retry other failures.
        currentCsrf = await authApi.csrf();
        setCsrf(currentCsrf);
        await authApi.logout(currentCsrf);
      }
      expireSession();
    } catch (cause) {
      const statusCode = (cause as { response?: { status?: number } }).response?.status;
      if (statusCode === 401) {
        // The server confirms there is no authenticated session to retain.
        expireSession();
        return;
      }
      setError(getErrorMessage(cause));
      setStatus("authenticated");
      throw cause;
    }
  }, [csrf, expireSession]);

  const value = useMemo(() => ({
    user, csrf, status, error, login, logout, clearError: () => setError(null),
  }), [user, csrf, status, error, login, logout]);

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  const context = useContext(AuthContext);
  if (!context) throw new Error("useAuth must be used within AuthProvider");
  return context;
}

import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { authApi, type AuthenticatedUser, type CsrfInfo, type LoginCredentials } from "../api/auth";
import {
  advanceAuthGeneration,
  clearCsrfInfo,
  getErrorMessage,
  setCsrfInfo,
  setUnauthorizedHandler,
} from "../api/client";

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
  // This records server evidence separately from UI readiness (which also requires CSRF).
  const serverSessionConfirmed = useRef(false);
  const lifecycleVersion = useRef(0);

  const expireSession = useCallback(() => {
    lifecycleVersion.current += 1;
    if (serverSessionConfirmed.current) {
      advanceAuthGeneration();
      serverSessionConfirmed.current = false;
    }
    clearCsrfInfo();
    setUser(null);
    setCsrf(null);
    setStatus("unauthenticated");
  }, []);

  useEffect(() => {
    setUnauthorizedHandler(expireSession);
    let active = true;
    const bootstrapVersion = lifecycleVersion.current;
    const isCurrentBootstrap = () => active && lifecycleVersion.current === bootstrapVersion;

    void authApi.currentUser()
      .then(async (currentUser) => {
        if (!isCurrentBootstrap()) return;

        // /me confirms the server session. The UI remains blocked until CSRF is ready.
        serverSessionConfirmed.current = true;
        try {
          const csrfInfo = await authApi.csrf();
          if (!isCurrentBootstrap()) return;
          setCsrfInfo(csrfInfo);
          setUser(currentUser);
          setCsrf(csrfInfo);
          setStatus("authenticated");
          setError(null);
        } catch (cause) {
          if (!isCurrentBootstrap()) return;
          // CSRF retrieval failure does not prove that the server session expired.
          clearCsrfInfo();
          setUser(null);
          setCsrf(null);
          setError(getErrorMessage(cause));
          setStatus("unauthenticated");
        }
      })
      .catch((cause: unknown) => {
        if (!isCurrentBootstrap()) return;
        if ((cause as { response?: { status?: number } }).response?.status === 401) {
          // Only /me 401 confirms that the session is no longer authenticated.
          expireSession();
        } else {
          clearCsrfInfo();
          setUser(null);
          setCsrf(null);
          setError(getErrorMessage(cause));
          setStatus("unauthenticated");
        }
      });

    return () => {
      active = false;
      lifecycleVersion.current += 1;
      setUnauthorizedHandler(undefined);
    };
  }, [expireSession]);

  const login = useCallback(async (credentials: LoginCredentials) => {
    const hadReadySession = status === "authenticated" && !!user && serverSessionConfirmed.current;
    const operationVersion = ++lifecycleVersion.current;
    advanceAuthGeneration();
    if (!serverSessionConfirmed.current) {
      clearCsrfInfo();
      setCsrf(null);
    }
    setError(null);
    setStatus("loading");

    let loginSucceeded = false;
    try {
      const initialCsrf = await authApi.csrf();
      if (operationVersion !== lifecycleVersion.current) return;
      const loggedInUser = await authApi.login(credentials, initialCsrf);
      if (operationVersion !== lifecycleVersion.current) return;

      loginSucceeded = true;
      serverSessionConfirmed.current = true;
      // Login may rotate the session. Hide the old identity until its new CSRF token is ready.
      clearCsrfInfo();
      setUser(null);
      setCsrf(null);
      const refreshedCsrf = await authApi.csrf();
      if (operationVersion !== lifecycleVersion.current) return;

      setCsrfInfo(refreshedCsrf);
      setUser(loggedInUser);
      setCsrf(refreshedCsrf);
      setStatus("authenticated");
    } catch (cause) {
      if (operationVersion !== lifecycleVersion.current) return;
      setError(getErrorMessage(cause));
      if (loginSucceeded) {
        // The server accepted login, but no usable UI session exists without CSRF.
        clearCsrfInfo();
        setUser(null);
        setCsrf(null);
        setStatus("unauthenticated");
      } else {
        setStatus(hadReadySession && serverSessionConfirmed.current ? "authenticated" : "unauthenticated");
      }
      throw cause;
    }
  }, [status, user]);

  const logout = useCallback(async () => {
    const operationVersion = ++lifecycleVersion.current;
    advanceAuthGeneration();
    setError(null);
    // Protected content stays hidden until the server confirms logout or failure.
    setStatus("loading");
    try {
      let currentCsrf = csrf ?? await authApi.csrf();
      if (operationVersion !== lifecycleVersion.current) return;
      try {
        await authApi.logout(currentCsrf);
        if (operationVersion !== lifecycleVersion.current) return;
      } catch (cause) {
        if (operationVersion !== lifecycleVersion.current) return;
        const statusCode = (cause as { response?: { status?: number } }).response?.status;
        if (statusCode !== 403) throw cause;

        // A 403 on logout may indicate stale CSRF; refresh and retry this operation once.
        currentCsrf = await authApi.csrf();
        if (operationVersion !== lifecycleVersion.current) return;
        setCsrfInfo(currentCsrf);
        setCsrf(currentCsrf);
        await authApi.logout(currentCsrf);
        if (operationVersion !== lifecycleVersion.current) return;
      }
      expireSession();
    } catch (cause) {
      if (operationVersion !== lifecycleVersion.current) return;
      const statusCode = (cause as { response?: { status?: number } }).response?.status;
      if (statusCode === 401) {
        // The logout endpoint confirms that there is no authenticated session to retain.
        expireSession();
        return;
      }
      setError(getErrorMessage(cause));
      setStatus(serverSessionConfirmed.current && !!user ? "authenticated" : "unauthenticated");
      throw cause;
    }
  }, [csrf, expireSession, user]);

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

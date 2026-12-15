import axios, { AxiosError, type InternalAxiosRequestConfig } from "axios";
import type { CsrfInfo } from "./auth";

declare module "axios" {
  interface AxiosRequestConfig {
    __teamOsAuthGeneration?: number;
  }
}

const api = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL ?? "",
  withCredentials: true,
  headers: { Accept: "application/json" },
});

let unauthorizedHandler: (() => void) | undefined;
let organizationAccessDeniedHandler: ((organizationId: string) => void) | undefined;
let csrfInfo: CsrfInfo | null = null;
let authGeneration = 0;

/** Publish the current session's CSRF contract for shared API mutations. */
export function setCsrfInfo(info: CsrfInfo) {
  csrfInfo = info;
}

/** Clear the in-memory token when the session is no longer authenticated. */
export function clearCsrfInfo() {
  csrfInfo = null;
}

/** Invalidate responses started under an earlier authentication lifecycle. */
export function advanceAuthGeneration() {
  authGeneration += 1;
}

export function setUnauthorizedHandler(handler: (() => void) | undefined) {
  unauthorizedHandler = handler;
}

export function setOrganizationAccessDeniedHandler(
  handler: ((organizationId: string) => void) | undefined,
) {
  organizationAccessDeniedHandler = handler;
}

function organizationIdFromRequest(config?: InternalAxiosRequestConfig): string | null {
  if (!config?.url) return null;
  try {
    const base = new URL(config.baseURL || window.location.origin, window.location.origin);
    const url = new URL(config.url, base);
    const match = /^\/api\/v1\/organizations\/([^/]+)(?:\/|$)/.exec(url.pathname);
    return match ? decodeURIComponent(match[1]) : null;
  } catch {
    return null;
  }
}

function isTeamOsApiRequest(config: InternalAxiosRequestConfig): boolean {
  try {
    const base = new URL(config.baseURL || window.location.origin, window.location.origin);
    const url = new URL(config.url ?? "", base);
    return url.origin === base.origin && url.pathname.startsWith("/api/");
  } catch {
    return false;
  }
}

api.interceptors.request.use((config) => {
  config.__teamOsAuthGeneration = authGeneration;
  const method = config.method?.toLowerCase();
  const unsafe = method === "post" || method === "put" || method === "patch" || method === "delete";

  if (unsafe && csrfInfo && isTeamOsApiRequest(config)) {
    // AxiosHeaders.has() is case-insensitive and preserves explicit caller headers.
    if (!config.headers.has(csrfInfo.headerName)) {
      config.headers.set(csrfInfo.headerName, csrfInfo.token);
    }
  }
  return config;
});

api.interceptors.response.use(
  (response) => response,
  (error: AxiosError) => {
    if (error.response?.status === 403) {
      const organizationId = organizationIdFromRequest(error.config);
      if (organizationId) organizationAccessDeniedHandler?.(organizationId);
    }
    if (error.response?.status === 401) {
      const requestUrl = error.config?.url ?? "";
      const isCredentialSubmission = /\/api\/v1\/auth\/(login|logout|csrf)(?:[/?]|$)/.test(requestUrl);
      if (
        !isCredentialSubmission &&
        error.config?.__teamOsAuthGeneration === authGeneration
      ) {
        unauthorizedHandler?.();
      }
    }
    return Promise.reject(error);
  },
);

export function getErrorMessage(error: unknown): string {
  if (axios.isAxiosError(error)) {
    if (!error.response) return "Unable to reach the server. Check your connection.";
    if (error.response.status === 403) return "This action is not allowed. Refresh and try again.";
    if (error.response.status >= 500) return "The server encountered an error. Try again later.";
    const detail = (error.response.data as { detail?: unknown } | undefined)?.detail;
    if (typeof detail === "string") return detail;
  }
  return "Something went wrong. Please try again.";
}

export default api;

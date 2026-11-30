import api from "./client";

export interface AuthenticatedUser {
  id: string;
  email: string;
}

export interface CsrfInfo {
  token: string;
  headerName: string;
}

export interface LoginCredentials {
  email: string;
  password: string;
}

export const authApi = {
  async currentUser() {
    return (await api.get<AuthenticatedUser>("/api/v1/auth/me")).data;
  },
  async csrf(signal?: AbortSignal) {
    return (await api.get<CsrfInfo>("/api/v1/auth/csrf", { signal })).data;
  },
  async login(credentials: LoginCredentials, csrf: CsrfInfo) {
    return (await api.post<AuthenticatedUser>("/api/v1/auth/login", credentials, {
      headers: { [csrf.headerName]: csrf.token },
    })).data;
  },
  async logout(csrf: CsrfInfo) {
    await api.post<void>("/api/v1/auth/logout", undefined, {
      headers: { [csrf.headerName]: csrf.token },
    });
  },
};

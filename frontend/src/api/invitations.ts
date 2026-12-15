import { authApi } from "./auth";
import api from "./client";

export interface InvitationPreviewResponse {
  organizationName: string;
  role: "MEMBER";
  expiresAt: string;
}

export const invitationsApi = {
  async preview(token: string) {
    const csrf = await authApi.csrf();
    return (await api.post<InvitationPreviewResponse>(
      "/api/v1/invitations/preview",
      { token },
      { headers: { [csrf.headerName]: csrf.token } },
    )).data;
  },
  async accept(token: string) {
    const response = await api.post<void>("/api/v1/invitations/accept", { token });
    return response.status === 204;
  },
  async register(token: string, email: string, password: string) {
    const csrf = await authApi.csrf();
    const response = await api.post<void>(
      "/api/v1/invitations/register",
      { token, email, password },
      { headers: { [csrf.headerName]: csrf.token } },
    );
    return response.status === 201;
  },
};

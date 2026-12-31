import api from "./client";

export interface CreateOrganizationInvitationRequest {
  email: string;
}

export type OrganizationInvitationRole = "MEMBER";
export type OrganizationInvitationStatus = "PENDING" | "ACCEPTED" | "REVOKED" | "EXPIRED";
export type InvitationEmailDeliveryStatus =
  | "QUEUED"
  | "PROCESSING"
  | "RETRY"
  | "SENT"
  | "FAILED"
  | "CANCELLED";

export interface OrganizationInvitationResponse {
  invitationId: string;
  email: string;
  role: OrganizationInvitationRole;
  status: OrganizationInvitationStatus;
  expiresAt: string;
  deliveryStatus: InvitationEmailDeliveryStatus | null;
}

const path = (organizationId: string) =>
  `/api/v1/organizations/${encodeURIComponent(organizationId)}/invitations`;

export const organizationInvitationsApi = {
  async list(organizationId: string) {
    return (await api.get<OrganizationInvitationResponse[]>(path(organizationId))).data;
  },
  async create(organizationId: string, request: CreateOrganizationInvitationRequest) {
    return (await api.post<OrganizationInvitationResponse>(
      path(organizationId),
      request,
    )).data;
  },
  async cancel(organizationId: string, invitationId: string) {
    await api.delete<void>(`${path(organizationId)}/${encodeURIComponent(invitationId)}`);
  },
  async resend(organizationId: string, invitationId: string) {
    return (await api.post<OrganizationInvitationResponse>(
      `${path(organizationId)}/${encodeURIComponent(invitationId)}/resend`,
    )).data;
  },
};

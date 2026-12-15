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
  | "FAILED";

export interface OrganizationInvitationResponse {
  invitationId: string;
  email: string;
  role: OrganizationInvitationRole;
  status: OrganizationInvitationStatus;
  expiresAt: string;
  deliveryStatus: InvitationEmailDeliveryStatus;
}

const path = (organizationId: string) =>
  `/api/v1/organizations/${encodeURIComponent(organizationId)}/invitations`;

export const organizationInvitationsApi = {
  async create(organizationId: string, request: CreateOrganizationInvitationRequest) {
    return (await api.post<OrganizationInvitationResponse>(
      path(organizationId),
      request,
    )).data;
  },
};

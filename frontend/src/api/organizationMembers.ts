import api from "./client";
import type { OrganizationRole } from "./organizations";

export type OrganizationMemberStatus = "ACTIVE" | "SUSPENDED";

export interface OrganizationMember {
  membershipId: string;
  userId: string;
  email: string;
  role: OrganizationRole;
  status: OrganizationMemberStatus;
  joinedAt: string;
}

export interface AddOrganizationMemberRequest {
  email: string;
}

export type ChangeableOrganizationRole = "ADMIN" | "MEMBER";

export interface ChangeOrganizationMemberRoleRequest {
  role: ChangeableOrganizationRole;
}

const path = (organizationId: string) =>
  `/api/v1/organizations/${encodeURIComponent(organizationId)}/members`;

export const organizationMembersApi = {
  async list(organizationId: string) {
    return (await api.get<OrganizationMember[]>(path(organizationId))).data;
  },
  async add(organizationId: string, request: AddOrganizationMemberRequest) {
    return (await api.post<OrganizationMember>(path(organizationId), request)).data;
  },
  async changeRole(
    organizationId: string,
    membershipId: string,
    request: ChangeOrganizationMemberRoleRequest,
  ) {
    return (await api.patch<OrganizationMember>(
      `${path(organizationId)}/${encodeURIComponent(membershipId)}/role`,
      request,
    )).data;
  },
  async remove(organizationId: string, membershipId: string) {
    await api.delete<void>(`${path(organizationId)}/${encodeURIComponent(membershipId)}`);
  },
};

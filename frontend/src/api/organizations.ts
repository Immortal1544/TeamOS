import api from "./client";

export type OrganizationRole = "OWNER" | "ADMIN" | "MEMBER";

export interface OrganizationSummary {
  id: string;
  name: string;
  slug: string;
  role: OrganizationRole;
}

export const organizationsApi = {
  async list() {
    return (await api.get<OrganizationSummary[]>("/api/v1/organizations")).data;
  },
};

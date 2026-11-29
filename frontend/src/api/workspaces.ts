import api from "./client";

export interface Workspace {
  id: string;
  organizationId: string;
  name: string;
  createdAt: string;
  updatedAt: string;
}

export const workspacesApi = {
  async list(organizationId: string) {
    return (await api.get<Workspace[]>(
      `/api/v1/organizations/${encodeURIComponent(organizationId)}/workspaces`,
    )).data;
  },
};

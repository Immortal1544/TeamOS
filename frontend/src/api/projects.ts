import api from "./client";

export interface Project {
  id: string;
  organizationId: string;
  workspaceId: string;
  name: string;
  description: string | null;
  createdAt: string;
  updatedAt: string;
}

export const projectsApi = {
  async list(organizationId: string, workspaceId: string) {
    return (await api.get<Project[]>(
      `/api/v1/organizations/${encodeURIComponent(organizationId)}`
        + `/workspaces/${encodeURIComponent(workspaceId)}/projects`,
    )).data;
  },
};

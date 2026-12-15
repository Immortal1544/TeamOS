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

export interface CreateProjectRequest {
  name: string;
  description: string | null;
}

export const projectsApi = {
  async list(organizationId: string, workspaceId: string) {
    return (await api.get<Project[]>(
      `/api/v1/organizations/${encodeURIComponent(organizationId)}`
        + `/workspaces/${encodeURIComponent(workspaceId)}/projects`,
    )).data;
  },
  async create(organizationId: string, workspaceId: string, request: CreateProjectRequest) {
    return (await api.post<Project>(
      `/api/v1/organizations/${encodeURIComponent(organizationId)}`
        + `/workspaces/${encodeURIComponent(workspaceId)}/projects`,
      request,
    )).data;
  },
};

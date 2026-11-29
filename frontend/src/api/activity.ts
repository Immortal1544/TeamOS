import api from "./client";

export type ActivityEventType =
  | "PROJECT_CREATED"
  | "PROJECT_UPDATED"
  | "TASK_CREATED"
  | "TASK_UPDATED"
  | "TASK_STATUS_CHANGED"
  | "TASK_ASSIGNED"
  | "TASK_REASSIGNED"
  | "TASK_UNASSIGNED"
  | "WORKSPACE_RENAMED";

export type ActivityResourceType = "WORKSPACE" | "PROJECT" | "TASK";

export interface ActivityEvent {
  id: string;
  organizationId: string;
  actorId: string;
  eventType: ActivityEventType;
  resourceType: ActivityResourceType;
  resourceId: string;
  metadata: Record<string, unknown> | null;
  createdAt: string;
}

export interface ActivityPage {
  items: ActivityEvent[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  hasNext: boolean;
  hasPrevious: boolean;
}

export const activityApi = {
  async list(organizationId: string, page = 0, size = 20) {
    return (await api.get<ActivityPage>(
      `/api/v1/organizations/${encodeURIComponent(organizationId)}/activities`,
      { params: { page, size } },
    )).data;
  },
};

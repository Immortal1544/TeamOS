import api from "./client";

export type TaskStatus = "TODO" | "IN_PROGRESS" | "DONE" | "CANCELLED";
export type TaskPriority = "LOW" | "MEDIUM" | "HIGH" | "URGENT";

export interface Task {
  id: string;
  version: number;
  organizationId: string;
  workspaceId: string;
  projectId: string;
  assigneeId: string | null;
  title: string;
  description: string | null;
  status: TaskStatus;
  priority: TaskPriority;
  dueDate: string | null;
  position: number;
  completedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface CreateTaskRequest {
  title: string;
  description: string | null;
  priority: TaskPriority;
  dueDate: string | null;
  position: number;
  assigneeId: string | null;
}

export interface UpdateTaskRequest {
  expectedVersion: number;
  title?: string;
  description?: string | null;
  status?: TaskStatus;
  priority?: TaskPriority;
  dueDate?: string | null;
  position?: number;
  assigneeId?: string | null;
}

const collectionPath = (organizationId: string, workspaceId: string, projectId: string) =>
  `/api/v1/organizations/${encodeURIComponent(organizationId)}`
    + `/workspaces/${encodeURIComponent(workspaceId)}`
    + `/projects/${encodeURIComponent(projectId)}/tasks`;

export const tasksApi = {
  async list(organizationId: string, workspaceId: string, projectId: string) {
    return (await api.get<Task[]>(collectionPath(organizationId, workspaceId, projectId))).data;
  },
  async create(organizationId: string, workspaceId: string, projectId: string, request: CreateTaskRequest) {
    return (await api.post<Task>(collectionPath(organizationId, workspaceId, projectId), request)).data;
  },
  async get(organizationId: string, workspaceId: string, projectId: string, taskId: string) {
    return (await api.get<Task>(`${collectionPath(organizationId, workspaceId, projectId)}/${encodeURIComponent(taskId)}`)).data;
  },
  async update(organizationId: string, workspaceId: string, projectId: string, taskId: string, request: UpdateTaskRequest) {
    return (await api.patch<Task>(`${collectionPath(organizationId, workspaceId, projectId)}/${encodeURIComponent(taskId)}`, request)).data;
  },
};

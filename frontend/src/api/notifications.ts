import api from "./client";

export type NotificationType = "TASK_ASSIGNED" | "TASK_REASSIGNED";

export interface Notification {
  id: string;
  organizationId: string;
  taskId: string;
  notificationType: NotificationType;
  createdAt: string;
  readAt: string | null;
}

export interface NotificationPage {
  items: Notification[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  hasNext: boolean;
  hasPrevious: boolean;
}

export interface UnreadCount {
  unreadCount: number;
}

export interface MarkAllReadResult {
  updatedCount: number;
}

const path = (organizationId: string) =>
  `/api/v1/organizations/${encodeURIComponent(organizationId)}/notifications`;

export const notificationsApi = {
  async list(organizationId: string, page = 0, size = 20) {
    return (await api.get<NotificationPage>(path(organizationId), { params: { page, size } })).data;
  },
  async unreadCount(organizationId: string) {
    return (await api.get<UnreadCount>(`${path(organizationId)}/unread-count`)).data;
  },
  async markRead(organizationId: string, notificationId: string) {
    return (await api.patch<Notification>(`${path(organizationId)}/${encodeURIComponent(notificationId)}/read`)).data;
  },
  async markAllRead(organizationId: string) {
    return (await api.patch<MarkAllReadResult>(`${path(organizationId)}/read-all`)).data;
  },
};

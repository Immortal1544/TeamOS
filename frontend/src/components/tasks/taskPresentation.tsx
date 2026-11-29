import type { Task, TaskPriority, TaskStatus } from "../../api/tasks";

export const TASK_STATUSES: TaskStatus[] = ["TODO", "IN_PROGRESS", "DONE", "CANCELLED"];
export const TASK_PRIORITIES: TaskPriority[] = ["LOW", "MEDIUM", "HIGH", "URGENT"];

export const STATUS_LABELS: Record<TaskStatus, string> = {
  TODO: "To do",
  IN_PROGRESS: "In progress",
  DONE: "Done",
  CANCELLED: "Cancelled",
};

const priorityStyles: Record<TaskPriority, string> = {
  LOW: "border-slate-700 bg-slate-800 text-slate-300",
  MEDIUM: "border-indigo-500/30 bg-indigo-500/10 text-indigo-300",
  HIGH: "border-violet-500/30 bg-violet-500/10 text-violet-300",
  URGENT: "border-rose-500/30 bg-rose-500/10 text-rose-300",
};

export function PriorityBadge({ priority }: { priority: TaskPriority }) {
  return <span className={`rounded-md border px-2 py-1 text-[11px] font-semibold uppercase tracking-wide ${priorityStyles[priority]}`}>{priority}</span>;
}

export function AssigneeLabel({ assigneeId }: { assigneeId: string | null }) {
  return <span className="text-xs text-slate-400">{assigneeId ? `Assignee · ${assigneeId.slice(0, 8)}` : "Unassigned"}</span>;
}

export function formatTaskDate(value: string | null) {
  if (!value) return "No due date";
  const date = new Date(`${value}T00:00:00`);
  return Number.isNaN(date.getTime()) ? value : new Intl.DateTimeFormat(undefined, { dateStyle: "medium" }).format(date);
}

export function nextTaskPosition(tasks: Task[]) {
  return tasks.reduce((maximum, task) => Math.max(maximum, task.position), -1) + 1;
}

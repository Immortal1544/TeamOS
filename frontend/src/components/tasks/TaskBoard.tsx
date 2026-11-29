import { CalendarDays, CircleDot, MoreHorizontal } from "lucide-react";
import type { Task, TaskStatus } from "../../api/tasks";
import { AssigneeLabel, formatTaskDate, PriorityBadge, STATUS_LABELS, TASK_STATUSES } from "./taskPresentation";

interface TaskBoardProps {
  tasks: Task[];
  updatingIds: Set<string>;
  onSelect(task: Task): void;
  onStatusChange(task: Task, status: TaskStatus): void;
}

export function TaskBoard({ tasks, updatingIds, onSelect, onStatusChange }: TaskBoardProps) {
  return (
    <div className="grid gap-4 xl:grid-cols-2 2xl:grid-cols-4">
      {TASK_STATUSES.map((status) => {
        const columnTasks = tasks.filter((task) => task.status === status);
        return (
          <section key={status} aria-labelledby={`column-${status}`} className="min-h-72 rounded-xl border border-slate-800 bg-slate-900/55 p-3">
            <header className="mb-3 flex items-center justify-between px-1 py-2">
              <h2 id={`column-${status}`} className="flex items-center gap-2 text-sm font-semibold text-slate-200">
                <CircleDot className={`h-3.5 w-3.5 ${status === "DONE" ? "text-emerald-400" : status === "CANCELLED" ? "text-slate-500" : "text-indigo-400"}`} />
                {STATUS_LABELS[status]}
              </h2>
              <span className="rounded-full bg-slate-800 px-2 py-0.5 text-xs text-slate-400">{columnTasks.length}</span>
            </header>
            <div className="space-y-3">
              {columnTasks.map((task) => (
                <article key={task.id} className="group rounded-lg border border-slate-800 bg-slate-950/80 p-4 shadow-sm transition hover:border-indigo-500/40 hover:bg-slate-900">
                  <div className="flex items-start justify-between gap-2">
                    <button onClick={() => onSelect(task)} className="min-w-0 flex-1 text-left">
                      <span className="block line-clamp-2 text-sm font-medium leading-5 text-slate-100 group-hover:text-white">{task.title}</span>
                    </button>
                    <button onClick={() => onSelect(task)} aria-label={`Open ${task.title} details`} className="rounded p-1 text-slate-600 opacity-100 hover:bg-slate-800 hover:text-slate-200 sm:opacity-0 sm:group-hover:opacity-100">
                      <MoreHorizontal className="h-4 w-4" />
                    </button>
                  </div>
                  {task.description && <p className="mt-2 line-clamp-2 text-xs leading-5 text-slate-500">{task.description}</p>}
                  <div className="mt-4 flex flex-wrap items-center justify-between gap-2">
                    <PriorityBadge priority={task.priority} />
                    <AssigneeLabel assigneeId={task.assigneeId} />
                  </div>
                  <div className="mt-3 flex items-center justify-between border-t border-slate-800 pt-3">
                    <span className="flex items-center gap-1.5 text-xs text-slate-500"><CalendarDays className="h-3.5 w-3.5" />{formatTaskDate(task.dueDate)}</span>
                    <label className="sr-only" htmlFor={`status-${task.id}`}>Change status for {task.title}</label>
                    <select
                      id={`status-${task.id}`}
                      aria-label={`Status for ${task.title}`}
                      value={task.status}
                      disabled={updatingIds.has(task.id)}
                      onChange={(event) => onStatusChange(task, event.target.value as TaskStatus)}
                      className="max-w-28 rounded-md border border-slate-800 bg-slate-900 px-2 py-1 text-[11px] text-slate-400 outline-none focus:border-indigo-500"
                    >
                      {TASK_STATUSES.map((option) => <option key={option} value={option}>{STATUS_LABELS[option]}</option>)}
                    </select>
                  </div>
                </article>
              ))}
              {columnTasks.length === 0 && <p className="rounded-lg border border-dashed border-slate-800 px-3 py-6 text-center text-xs text-slate-600">No tasks here</p>}
            </div>
          </section>
        );
      })}
    </div>
  );
}

import { ArrowDownUp } from "lucide-react";
import type { Task } from "../../api/tasks";
import { AssigneeLabel, formatTaskDate, PriorityBadge, STATUS_LABELS } from "./taskPresentation";

export type TaskSort = "updatedAt" | "title" | "dueDate" | "priority" | "status";

export function TaskList({ tasks, onSelect, sort, onSortChange }: {
  tasks: Task[];
  onSelect(task: Task): void;
  sort: TaskSort;
  onSortChange(sort: TaskSort): void;
}) {
  return (
    <div className="overflow-hidden rounded-xl border border-slate-800 bg-slate-900/60">
      <div className="flex items-center justify-between border-b border-slate-800 px-4 py-3">
        <p className="text-sm text-slate-400">{tasks.length} {tasks.length === 1 ? "task" : "tasks"}</p>
        <label className="flex items-center gap-2 text-xs text-slate-500">
          <ArrowDownUp className="h-3.5 w-3.5" /> Sort by
          <select value={sort} onChange={(event) => onSortChange(event.target.value as TaskSort)} className="rounded-md border border-slate-700 bg-slate-950 px-2 py-1.5 text-xs text-slate-200">
            <option value="updatedAt">Recently updated</option>
            <option value="title">Title</option>
            <option value="dueDate">Due date</option>
            <option value="priority">Priority</option>
            <option value="status">Status</option>
          </select>
        </label>
      </div>
      <div className="overflow-x-auto">
        <table className="w-full min-w-[760px] text-left text-sm">
          <thead className="bg-slate-950/60 text-xs uppercase tracking-wider text-slate-500">
            <tr><th className="px-4 py-3 font-medium">Task</th><th className="px-4 py-3 font-medium">Status</th><th className="px-4 py-3 font-medium">Priority</th><th className="px-4 py-3 font-medium">Assignee</th><th className="px-4 py-3 font-medium">Due date</th></tr>
          </thead>
          <tbody className="divide-y divide-slate-800">
            {tasks.map((task) => (
              <tr key={task.id} className="text-slate-300 transition hover:bg-slate-800/50">
                <td className="max-w-xs px-4 py-3 font-medium text-slate-100"><button onClick={() => onSelect(task)} className="text-left outline-none hover:text-violet-300 focus-visible:underline">{task.title}</button></td>
                <td className="px-4 py-3 text-slate-400">{STATUS_LABELS[task.status]}</td>
                <td className="px-4 py-3"><PriorityBadge priority={task.priority} /></td>
                <td className="px-4 py-3"><AssigneeLabel assigneeId={task.assigneeId} /></td>
                <td className="px-4 py-3 text-slate-400">{formatTaskDate(task.dueDate)}</td>
              </tr>
            ))}
            {tasks.length === 0 && <tr><td colSpan={5} className="px-4 py-12 text-center text-sm text-slate-500">No matching tasks.</td></tr>}
          </tbody>
        </table>
      </div>
    </div>
  );
}

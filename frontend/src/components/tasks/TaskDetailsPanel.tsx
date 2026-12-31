import { useEffect, useState, type FormEvent } from "react";
import { CalendarDays, Clock3, X } from "lucide-react";
import type { Task, TaskPriority, TaskStatus, UpdateTaskRequest } from "../../api/tasks";
import { AssigneeInput } from "./AssigneeInput";
import { AssigneeLabel, formatTaskDate, STATUS_LABELS, TASK_PRIORITIES, TASK_STATUSES } from "./taskPresentation";
import { useDialogAccessibility } from "./useDialogAccessibility";

interface TaskConflict {
  latestTask: Task | null;
  loading: boolean;
  error: string | null;
}

export function TaskDetailsPanel({ task, canAssign, organizationId, saving, error, conflict, onClose, onSave, onReloadServer, onReapplyDraft, onRetryConflict }: {
  task: Task;
  canAssign: boolean;
  organizationId: string;
  saving: boolean;
  error: string | null;
  conflict: TaskConflict | null;
  onClose(): void;
  onSave(request: UpdateTaskRequest): Promise<void>;
  onReloadServer(): void;
  onReapplyDraft(): void;
  onRetryConflict(): void;
}) {
  const [title, setTitle] = useState(task.title);
  const [description, setDescription] = useState(task.description ?? "");
  const [status, setStatus] = useState<TaskStatus>(task.status);
  const [priority, setPriority] = useState<TaskPriority>(task.priority);
  const [dueDate, setDueDate] = useState(task.dueDate ?? "");
  const [assigneeId, setAssigneeId] = useState(task.assigneeId ?? "");
  const [baseVersion, setBaseVersion] = useState(task.version);
  const [validationError, setValidationError] = useState<string | null>(null);
  const [draftNotice, setDraftNotice] = useState<string | null>(null);
  const dialogRef = useDialogAccessibility<HTMLElement>(onClose, saving);

  useEffect(() => {
    setTitle(task.title);
    setDescription(task.description ?? "");
    setStatus(task.status);
    setPriority(task.priority);
    setDueDate(task.dueDate ?? "");
    setAssigneeId(task.assigneeId ?? "");
    setBaseVersion(task.version);
    setValidationError(null);
    setDraftNotice(null);
  }, [task.id]);

  // Update base version when task version changes (after successful save)
  // without resetting form fields (preserving draft)
  useEffect(() => {
    setBaseVersion(task.version);
  }, [task.version]);

  function reloadServerValues() {
    if (!conflict?.latestTask) return;
    setTitle(conflict.latestTask.title);
    setDescription(conflict.latestTask.description ?? "");
    setStatus(conflict.latestTask.status);
    setPriority(conflict.latestTask.priority);
    setDueDate(conflict.latestTask.dueDate ?? "");
    setAssigneeId(conflict.latestTask.assigneeId ?? "");
    setBaseVersion(conflict.latestTask.version);
    setValidationError(null);
    setDraftNotice("Server values loaded. Your previous draft was replaced by your choice.");
    onReloadServer();
  }

  function keepDraft() {
    setDraftNotice("Your draft is preserved. Review it and save again to apply it over the latest server version.");
    onReapplyDraft();
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const cleanTitle = title.trim();
    if (!cleanTitle || cleanTitle.length > 200) {
      setValidationError("Enter a title between 1 and 200 characters.");
      return;
    }
    if (description.length > 10_000) {
      setValidationError("Description must be 10,000 characters or fewer.");
      return;
    }
    const update: UpdateTaskRequest = {
      expectedVersion: baseVersion,
      title: cleanTitle,
      description: description || null,
      status,
      priority,
      dueDate: dueDate || null,
    };
    if (canAssign && (assigneeId.trim() || null) !== task.assigneeId) {
      update.assigneeId = assigneeId.trim() || null;
    }

    setValidationError(null);
    try {
      await onSave(update);
    } catch {
      // The parent passes the server error back through the error prop.
    }
  }

  return (
    <div className="fixed inset-0 z-40 flex justify-end bg-black/55 backdrop-blur-[2px]" onMouseDown={(event) => { if (event.target === event.currentTarget && !saving) onClose(); }}>
      <aside ref={dialogRef} tabIndex={-1} role="dialog" aria-modal="true" aria-labelledby="task-detail-title" aria-describedby="task-detail-description" className="flex h-full w-full max-w-xl flex-col border-l border-slate-700 bg-slate-950 shadow-2xl shadow-black/60 outline-none">
        <header className="flex items-start justify-between border-b border-slate-800 px-6 py-5">
          <div><p className="text-xs font-semibold uppercase tracking-[0.2em] text-violet-300">Task details</p><h2 id="task-detail-title" className="mt-1 text-lg font-semibold text-white">{task.title}</h2><p id="task-detail-description" className="sr-only">Review and edit this task. Save changes to update the project.</p></div>
          <button type="button" onClick={onClose} disabled={saving} aria-label="Close task details" className="rounded-lg p-2 text-slate-400 hover:bg-slate-800 hover:text-white disabled:cursor-not-allowed disabled:opacity-50"><X className="h-4 w-4" /></button>
        </header>
        <form onSubmit={submit} className="flex min-h-0 flex-1 flex-col">
          <div className="flex-1 space-y-5 overflow-y-auto px-6 py-6">
            {(validationError || error) && <p role="alert" className="rounded-lg border border-rose-900/60 bg-rose-950/40 px-4 py-3 text-sm text-rose-200">{validationError ?? error}</p>}
            {conflict && <section role="alert" aria-live="assertive" className="space-y-3 rounded-lg border border-amber-700/50 bg-amber-950/30 p-4 text-sm text-amber-100">
              <div><h3 className="font-semibold">This task changed while you were editing.</h3><p className="mt-1 text-amber-200/80">Your draft is preserved. Choose how to continue with the latest server version.</p></div>
              {conflict.loading && <p role="status" className="text-xs text-amber-200/80">Loading latest server values…</p>}
              {conflict.error && <p role="alert" className="text-xs text-rose-200">{conflict.error}</p>}
              <div className="flex flex-wrap gap-2">
                <button type="button" disabled={!conflict.latestTask || conflict.loading} onClick={reloadServerValues} className="rounded-md border border-amber-700/60 px-3 py-2 text-xs font-medium hover:bg-amber-900/40 disabled:cursor-not-allowed disabled:opacity-50">Reload server values</button>
                <button type="button" disabled={!conflict.latestTask || conflict.loading} onClick={keepDraft} className="rounded-md bg-amber-200 px-3 py-2 text-xs font-semibold text-slate-950 hover:bg-amber-100 disabled:cursor-not-allowed disabled:opacity-50">Keep and reapply my draft</button>
                {conflict.error && <button type="button" disabled={conflict.loading} onClick={onRetryConflict} className="rounded-md border border-amber-700/60 px-3 py-2 text-xs font-medium hover:bg-amber-900/40 disabled:opacity-50">Retry loading</button>}
              </div>
            </section>}
            {draftNotice && <p role="status" className="rounded-lg border border-indigo-700/40 bg-indigo-950/30 px-4 py-3 text-sm text-indigo-200">{draftNotice}</p>}
            <label className="block text-sm font-medium text-slate-300">Title
              <input required maxLength={200} value={title} onChange={(event) => setTitle(event.target.value)} className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-900 px-3 py-2.5 text-white outline-none focus:border-violet-500" />
            </label>
            <label className="block text-sm font-medium text-slate-300">Description
              <textarea maxLength={10_000} rows={6} value={description} onChange={(event) => setDescription(event.target.value)} className="mt-2 w-full resize-y rounded-lg border border-slate-700 bg-slate-900 px-3 py-3 text-sm leading-6 text-slate-200 outline-none focus:border-violet-500" />
            </label>
            <div className="grid gap-4 sm:grid-cols-2">
              <label className="block text-sm font-medium text-slate-300">Status
                <select value={status} onChange={(event) => setStatus(event.target.value as TaskStatus)} className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-900 px-3 py-2.5 text-white outline-none focus:border-violet-500">
                  {TASK_STATUSES.map((option) => <option key={option} value={option}>{STATUS_LABELS[option]}</option>)}
                </select>
              </label>
              <label className="block text-sm font-medium text-slate-300">Priority
                <select value={priority} onChange={(event) => setPriority(event.target.value as TaskPriority)} className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-900 px-3 py-2.5 text-white outline-none focus:border-violet-500">
                  {TASK_PRIORITIES.map((option) => <option key={option} value={option}>{option}</option>)}
                </select>
              </label>
            </div>
            <label className="block text-sm font-medium text-slate-300">Due date
              <input type="date" value={dueDate} onChange={(event) => setDueDate(event.target.value)} className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-900 px-3 py-2.5 text-white outline-none focus:border-violet-500" />
            </label>
            {canAssign
              ? <AssigneeInput key={organizationId} organizationId={organizationId} value={assigneeId} onChange={setAssigneeId} disabled={saving} />
              : <div className="space-y-1"><AssigneeLabel assigneeId={task.assigneeId} /><p className="text-xs text-slate-500">Only organization admins can change assignment.</p></div>}
            <section className="rounded-lg border border-slate-800 bg-slate-900/60 p-4">
              <h3 className="text-xs font-semibold uppercase tracking-wider text-slate-500">Metadata</h3>
              <dl className="mt-3 grid grid-cols-2 gap-x-4 gap-y-3 text-xs">
                <Metadata label="Task ID" value={task.id} />
                <Metadata label="Position" value={String(task.position)} />
                <Metadata label="Created" value={formatDateTime(task.createdAt)} icon={<CalendarDays className="h-3 w-3" />} />
                <Metadata label="Updated" value={formatDateTime(task.updatedAt)} icon={<Clock3 className="h-3 w-3" />} />
                <Metadata label="Completed" value={task.completedAt ? formatDateTime(task.completedAt) : "Not completed"} />
              </dl>
            </section>
          </div>
          <footer className="flex justify-end gap-3 border-t border-slate-800 px-6 py-4">
            <button type="button" disabled={saving} onClick={onClose} className="rounded-lg px-4 py-2.5 text-sm text-slate-300 hover:bg-slate-800 disabled:opacity-50">Close</button>
            <button disabled={saving || !!conflict} className="rounded-lg bg-violet-500 px-5 py-2.5 text-sm font-semibold text-white hover:bg-violet-400 disabled:opacity-60">{saving ? "Saving…" : "Save changes"}</button>
          </footer>
        </form>
      </aside>
    </div>
  );
}

function Metadata({ label, value, icon }: { label: string; value: string; icon?: React.ReactNode }) {
  return <div className="min-w-0"><dt className="text-slate-500">{label}</dt><dd className="mt-1 flex items-center gap-1 truncate text-slate-300">{icon}{value}</dd></div>;
}

function formatDateTime(value: string) {
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" }).format(date);
}


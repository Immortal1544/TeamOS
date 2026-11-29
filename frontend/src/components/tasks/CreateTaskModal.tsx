import { useState, type FormEvent } from "react";
import { X } from "lucide-react";
import type { CreateTaskRequest, TaskPriority } from "../../api/tasks";
import { getErrorMessage } from "../../api/client";
import { TASK_PRIORITIES } from "./taskPresentation";
import { useDialogAccessibility } from "./useDialogAccessibility";

export function CreateTaskModal({ onClose, onCreate, canAssign, position, returnFocusTo }: {
  onClose(): void;
  onCreate(request: CreateTaskRequest): Promise<void>;
  canAssign: boolean;
  position: number;
  returnFocusTo: HTMLElement | null;
}) {
  const [title, setTitle] = useState("");
  const [description, setDescription] = useState("");
  const [priority, setPriority] = useState<TaskPriority>("MEDIUM");
  const [dueDate, setDueDate] = useState("");
  const [assigneeId, setAssigneeId] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const dialogRef = useDialogAccessibility<HTMLElement>(onClose, saving, returnFocusTo);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const cleanTitle = title.trim();
    if (!cleanTitle || cleanTitle.length > 200) {
      setError("Enter a title between 1 and 200 characters.");
      return;
    }
    if (description.length > 10_000) {
      setError("Description must be 10,000 characters or fewer.");
      return;
    }
    if (canAssign && assigneeId.trim() && !isUuid(assigneeId.trim())) {
      setError("Assignee must be a valid user UUID.");
      return;
    }

    setSaving(true);
    setError(null);
    try {
      await onCreate({
        title: cleanTitle,
        description: description || null,
        priority,
        dueDate: dueDate || null,
        position,
        assigneeId: canAssign && assigneeId.trim() ? assigneeId.trim() : null,
      });
    } catch (cause) {
      setError(getErrorMessage(cause));
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4 backdrop-blur-sm" onMouseDown={(event) => { if (event.target === event.currentTarget && !saving) onClose(); }}>
      <section ref={dialogRef} tabIndex={-1} role="dialog" aria-modal="true" aria-labelledby="create-task-title" aria-describedby="create-task-description" className="w-full max-w-xl overflow-hidden rounded-2xl border border-slate-700 bg-slate-900 shadow-2xl shadow-black/50 outline-none">
        <header className="flex items-start justify-between border-b border-slate-800 px-6 py-5">
          <div><p className="text-xs font-semibold uppercase tracking-[0.2em] text-violet-300">New item</p><h2 id="create-task-title" className="mt-1 text-xl font-semibold text-white">Create task</h2><p id="create-task-description" className="sr-only">Enter task details, then choose Create task to add it to this project.</p></div>
          <button type="button" onClick={onClose} disabled={saving} aria-label="Close task form" className="rounded-lg p-2 text-slate-400 hover:bg-slate-800 hover:text-white disabled:cursor-not-allowed disabled:opacity-50"><X className="h-4 w-4" /></button>
        </header>
        <form onSubmit={submit} className="space-y-5 p-6">
          {error && <p role="alert" className="rounded-lg border border-rose-900/60 bg-rose-950/40 px-4 py-3 text-sm text-rose-200">{error}</p>}
          <label className="block text-sm font-medium text-slate-300">Title <span className="text-rose-300">*</span>
            <input autoFocus required maxLength={200} value={title} onChange={(event) => setTitle(event.target.value)} placeholder="What needs to get done?" className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-3 text-white outline-none transition placeholder:text-slate-600 focus:border-violet-500" />
          </label>
          <label className="block text-sm font-medium text-slate-300">Description
            <textarea maxLength={10_000} rows={4} value={description} onChange={(event) => setDescription(event.target.value)} placeholder="Add context or acceptance criteria…" className="mt-2 w-full resize-y rounded-lg border border-slate-700 bg-slate-950 px-3 py-3 text-sm text-white outline-none transition placeholder:text-slate-600 focus:border-violet-500" />
          </label>
          <div className="grid gap-4 sm:grid-cols-2">
            <label className="block text-sm font-medium text-slate-300">Priority
              <select value={priority} onChange={(event) => setPriority(event.target.value as TaskPriority)} className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2.5 text-white outline-none focus:border-violet-500">
                {TASK_PRIORITIES.map((option) => <option key={option} value={option}>{option}</option>)}
              </select>
            </label>
            <label className="block text-sm font-medium text-slate-300">Due date
              <input type="date" value={dueDate} onChange={(event) => setDueDate(event.target.value)} className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2.5 text-white outline-none focus:border-violet-500" />
            </label>
          </div>
          {canAssign && <AssigneeInput value={assigneeId} onChange={setAssigneeId} />}
          <footer className="flex justify-end gap-3 border-t border-slate-800 pt-5">
            <button type="button" onClick={onClose} disabled={saving} className="rounded-lg px-4 py-2.5 text-sm text-slate-300 hover:bg-slate-800 disabled:opacity-50">Cancel</button>
            <button disabled={saving} className="rounded-lg bg-violet-500 px-5 py-2.5 text-sm font-semibold text-white shadow-lg shadow-violet-950/30 transition hover:bg-violet-400 disabled:opacity-60">{saving ? "Creating…" : "Create task"}</button>
          </footer>
        </form>
      </section>
    </div>
  );
}

export function AssigneeInput({ value, onChange, disabled = false }: { value: string; onChange(value: string): void; disabled?: boolean }) {
  return (
    <label className="block text-sm font-medium text-slate-300">Assignee user ID
      <input disabled={disabled} value={value} onChange={(event) => onChange(event.target.value)} placeholder="Optional UUID" className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2.5 text-sm text-white outline-none focus:border-violet-500 disabled:opacity-50" />
      <span className="mt-1 block text-xs font-normal text-slate-500">Enter a member UUID. Leave blank for unassigned.</span>
    </label>
  );
}

function isUuid(value: string) {
  return /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
}

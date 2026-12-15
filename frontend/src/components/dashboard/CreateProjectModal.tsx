import { useEffect, useRef, useState, type FormEvent } from "react";
import { X } from "lucide-react";
import { getErrorMessage } from "../../api/client";
import type { CreateProjectRequest } from "../../api/projects";
import { useDialogAccessibility } from "../tasks/useDialogAccessibility";

export function CreateProjectModal({
  onClose,
  onCreate,
  returnFocusTo,
}: {
  onClose(): void;
  onCreate(request: CreateProjectRequest): Promise<unknown>;
  returnFocusTo: HTMLElement | null;
}) {
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const savingRef = useRef(false);
  const mounted = useRef(false);
  const dialogRef = useDialogAccessibility<HTMLElement>(onClose, saving, returnFocusTo);

  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (savingRef.current) return;
    const normalizedName = name.trim();
    const normalizedDescription = description.trim();
    if (!normalizedName || normalizedName.length > 150) {
      setError("Enter a project name between 1 and 150 characters.");
      return;
    }
    if (normalizedDescription.length > 10_000) {
      setError("Project description must not exceed 10000 characters.");
      return;
    }

    savingRef.current = true;
    setSaving(true);
    setError(null);
    try {
      await onCreate({ name: normalizedName, description: normalizedDescription || null });
      if (mounted.current) onClose();
    } catch (cause) {
      if (mounted.current) {
        setError(cause instanceof Error && cause.name === "Error"
          ? cause.message
          : getErrorMessage(cause));
      }
    } finally {
      savingRef.current = false;
      if (mounted.current) setSaving(false);
    }
  }

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4 backdrop-blur-sm"
      onMouseDown={(event) => {
        if (event.target === event.currentTarget && !saving) onClose();
      }}
    >
      <section
        ref={dialogRef}
        tabIndex={-1}
        role="dialog"
        aria-modal="true"
        aria-labelledby="create-project-title"
        aria-describedby="create-project-description"
        className="w-full max-w-lg overflow-hidden rounded-2xl border border-slate-700 bg-slate-900 shadow-2xl shadow-black/50 outline-none"
      >
        <header className="flex items-start justify-between border-b border-slate-800 px-6 py-5">
          <div>
            <p className="text-xs font-semibold uppercase tracking-[0.2em] text-violet-300">Project</p>
            <h2 id="create-project-title" className="mt-1 text-xl font-semibold text-white">Create project</h2>
            <p id="create-project-description" className="mt-1 text-sm text-slate-400">Add a project to this workspace.</p>
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={saving}
            aria-label="Close project form"
            className="rounded-lg p-2 text-slate-400 hover:bg-slate-800 hover:text-white disabled:cursor-not-allowed disabled:opacity-50"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </header>
        <form onSubmit={submit} className="space-y-5 p-6">
          {error && <p role="alert" className="rounded-lg border border-rose-900/60 bg-rose-950/40 px-4 py-3 text-sm text-rose-200">{error}</p>}
          <div>
            <label htmlFor="project-name" className="block text-sm font-medium text-slate-300">
              Project name <span className="text-rose-300">*</span>
            </label>
            <input
              id="project-name"
              autoFocus
              required
              maxLength={150}
              value={name}
              onChange={(event) => { setName(event.target.value); setError(null); }}
              placeholder="Website redesign"
              className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-3 text-white outline-none transition placeholder:text-slate-600 focus:border-violet-500"
            />
            <p className="mt-1 text-right text-xs text-slate-500">{name.length}/150</p>
          </div>
          <div>
            <label htmlFor="project-description" className="block text-sm font-medium text-slate-300">Description</label>
            <textarea
              id="project-description"
              maxLength={10_000}
              rows={4}
              value={description}
              onChange={(event) => { setDescription(event.target.value); setError(null); }}
              placeholder="What is this project about?"
              className="mt-2 w-full resize-y rounded-lg border border-slate-700 bg-slate-950 px-3 py-3 text-sm text-white outline-none transition placeholder:text-slate-600 focus:border-violet-500"
            />
          </div>
          <footer className="flex justify-end gap-3 border-t border-slate-800 pt-5">
            <button
              type="button"
              onClick={onClose}
              disabled={saving}
              className="rounded-lg px-4 py-2.5 text-sm text-slate-300 hover:bg-slate-800 disabled:opacity-50"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={saving}
              className="rounded-lg bg-violet-500 px-5 py-2.5 text-sm font-semibold text-white shadow-lg shadow-violet-950/30 transition hover:bg-violet-400 disabled:opacity-60"
            >
              {saving ? "Creating..." : "Create project"}
            </button>
          </footer>
        </form>
      </section>
    </div>
  );
}

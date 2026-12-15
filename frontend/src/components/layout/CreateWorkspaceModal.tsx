import { useEffect, useRef, useState, type FormEvent } from "react";
import { X } from "lucide-react";
import { getErrorMessage } from "../../api/client";
import { useDialogAccessibility } from "../tasks/useDialogAccessibility";

export function CreateWorkspaceModal({
  onClose,
  onCreate,
  returnFocusTo,
}: {
  onClose(): void;
  onCreate(name: string): Promise<unknown>;
  returnFocusTo: HTMLElement | null;
}) {
  const [name, setName] = useState("");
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
    if (!normalizedName || normalizedName.length > 150) {
      setError("Enter a workspace name between 1 and 150 characters.");
      return;
    }

    savingRef.current = true;
    setSaving(true);
    setError(null);
    try {
      await onCreate(normalizedName);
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
        aria-labelledby="create-workspace-title"
        aria-describedby="create-workspace-description"
        className="w-full max-w-md overflow-hidden rounded-2xl border border-slate-700 bg-slate-900 shadow-2xl shadow-black/50 outline-none"
      >
        <header className="flex items-start justify-between border-b border-slate-800 px-6 py-5">
          <div>
            <p className="text-xs font-semibold uppercase tracking-[0.2em] text-violet-300">Workspace</p>
            <h2 id="create-workspace-title" className="mt-1 text-xl font-semibold text-white">Create workspace</h2>
            <p id="create-workspace-description" className="mt-1 text-sm text-slate-400">Give your team a place to organize projects.</p>
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={saving}
            aria-label="Close workspace form"
            className="rounded-lg p-2 text-slate-400 hover:bg-slate-800 hover:text-white disabled:cursor-not-allowed disabled:opacity-50"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </header>
        <form onSubmit={submit} className="space-y-5 p-6">
          {error && <p role="alert" className="rounded-lg border border-rose-900/60 bg-rose-950/40 px-4 py-3 text-sm text-rose-200">{error}</p>}
          <label htmlFor="workspace-name" className="block text-sm font-medium text-slate-300">
            Workspace name <span className="text-rose-300">*</span>
          </label>
          <input
            id="workspace-name"
            autoFocus
            required
            maxLength={150}
            value={name}
            onChange={(event) => { setName(event.target.value); setError(null); }}
            placeholder="Engineering"
            className="-mt-3 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-3 text-white outline-none transition placeholder:text-slate-600 focus:border-violet-500"
          />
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
              {saving ? "Creating..." : "Create workspace"}
            </button>
          </footer>
        </form>
      </section>
    </div>
  );
}

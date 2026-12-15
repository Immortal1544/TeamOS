import { useEffect, useRef, useState, type FormEvent } from "react";
import { UserPlus, X } from "lucide-react";
import { getErrorMessage } from "../../api/client";
import { useDialogAccessibility } from "../tasks/useDialogAccessibility";

function memberRequestError(cause: unknown) {
  const status = (cause as { response?: { status?: number } } | null)?.response?.status;
  if (status === 401) return "Your session has expired. Sign in again.";
  if (status === 403) return "You do not have permission to add members to this organization.";
  if (status === 404) return "No registered user was found with that email address.";
  if (status === 409) return "This user is already a member of the organization.";
  return getErrorMessage(cause);
}

export function AddOrganizationMemberModal({
  organizationId,
  onClose,
  onAdd,
  returnFocusTo,
}: {
  organizationId: string;
  onClose(): void;
  onAdd(organizationId: string, email: string): Promise<void>;
  returnFocusTo: HTMLElement | null;
}) {
  const [email, setEmail] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState(false);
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

    const normalizedEmail = email.trim();
    if (!normalizedEmail || normalizedEmail.length > 320
      || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(normalizedEmail)) {
      setError("Enter a valid email address (up to 320 characters).");
      return;
    }

    savingRef.current = true;
    setSaving(true);
    setError(null);
    try {
      await onAdd(organizationId, normalizedEmail);
      if (mounted.current) setSuccess(true);
    } catch (cause) {
      if (mounted.current) setError(memberRequestError(cause));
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
        aria-labelledby="add-member-title"
        aria-describedby="add-member-description"
        className="w-full max-w-md overflow-hidden rounded-2xl border border-slate-700 bg-slate-900 shadow-2xl shadow-black/50 outline-none"
      >
        <header className="flex items-start justify-between border-b border-slate-800 px-6 py-5">
          <div>
            <p className="flex items-center gap-2 text-xs font-semibold uppercase tracking-[0.2em] text-violet-300">
              <UserPlus className="h-4 w-4" aria-hidden="true" /> Organization
            </p>
            <h2 id="add-member-title" className="mt-1 text-xl font-semibold text-white">Add a member</h2>
            <p id="add-member-description" className="mt-1 text-sm text-slate-400">
              Add an existing TeamOS user as a member.
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={saving}
            aria-label="Close add member dialog"
            className="rounded-lg p-2 text-slate-400 hover:bg-slate-800 hover:text-white disabled:cursor-not-allowed disabled:opacity-50"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </header>

        {success ? (
          <div className="space-y-5 p-6">
            <p role="status" className="rounded-lg border border-emerald-900/60 bg-emerald-950/30 px-4 py-3 text-sm text-emerald-200">
              Member added. The organization member list is refreshing.
            </p>
            <footer className="flex justify-end border-t border-slate-800 pt-5">
              <button
                type="button"
                onClick={onClose}
                className="rounded-lg bg-violet-500 px-5 py-2.5 text-sm font-semibold text-white hover:bg-violet-400"
              >
                Done
              </button>
            </footer>
          </div>
        ) : (
          <form onSubmit={submit} className="space-y-5 p-6">
            {error && <p role="alert" className="rounded-lg border border-rose-900/60 bg-rose-950/40 px-4 py-3 text-sm text-rose-200">{error}</p>}
            <label htmlFor="member-email" className="block text-sm font-medium text-slate-300">
              Email address <span className="text-rose-300">*</span>
              <input
                id="member-email"
                type="email"
                required
                maxLength={320}
                autoComplete="email"
                value={email}
                onChange={(event) => { setEmail(event.target.value); setError(null); }}
                disabled={saving}
                placeholder="teammate@example.com"
                className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-3 text-white outline-none transition placeholder:text-slate-600 focus:border-violet-500 disabled:opacity-60"
              />
            </label>
            <p className="-mt-3 text-xs text-slate-500">The user must already have a TeamOS account. They will be added with the Member role.</p>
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
                className="rounded-lg bg-violet-500 px-5 py-2.5 text-sm font-semibold text-white shadow-lg shadow-violet-950/30 transition hover:bg-violet-400 disabled:cursor-not-allowed disabled:opacity-60"
              >
                {saving ? "Adding..." : "Add member"}
              </button>
            </footer>
          </form>
        )}
      </section>
    </div>
  );
}

import { useEffect, useRef, useState, type FormEvent } from "react";
import { MailPlus, X } from "lucide-react";
import type { OrganizationInvitationResponse } from "../../api/organizationInvitations";
import { getErrorMessage } from "../../api/client";
import { useDialogAccessibility } from "../tasks/useDialogAccessibility";

function formatExpiresAt(value: string) {
  const date = new Date(value);
  return Number.isNaN(date.getTime())
    ? value
    : new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" }).format(date);
}

export function CreateOrganizationInvitationModal({
  organizationId,
  onClose,
  onCreate,
  returnFocusTo,
}: {
  organizationId: string;
  onClose(): void;
  onCreate(organizationId: string, email: string): Promise<OrganizationInvitationResponse>;
  returnFocusTo: HTMLElement | null;
}) {
  const [email, setEmail] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [invitation, setInvitation] = useState<OrganizationInvitationResponse | null>(null);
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
      const response = await onCreate(organizationId, normalizedEmail);
      if (mounted.current) setInvitation(response);
    } catch (cause) {
      if (mounted.current) setError(getErrorMessage(cause));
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
        aria-labelledby="create-invitation-title"
        aria-describedby="create-invitation-description"
        className="w-full max-w-md overflow-hidden rounded-2xl border border-slate-700 bg-slate-900 shadow-2xl shadow-black/50 outline-none"
      >
        <header className="flex items-start justify-between border-b border-slate-800 px-6 py-5">
          <div>
            <p className="flex items-center gap-2 text-xs font-semibold uppercase tracking-[0.2em] text-violet-300">
              <MailPlus className="h-4 w-4" aria-hidden="true" /> Organization
            </p>
            <h2 id="create-invitation-title" className="mt-1 text-xl font-semibold text-white">
              Invite a member
            </h2>
            <p id="create-invitation-description" className="mt-1 text-sm text-slate-400">
              Invite someone to join this organization as a Member.
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={saving}
            aria-label="Close invitation dialog"
            className="rounded-lg p-2 text-slate-400 hover:bg-slate-800 hover:text-white disabled:cursor-not-allowed disabled:opacity-50"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </header>

        {invitation ? (
          <div className="space-y-5 p-6">
            <div
              role={invitation.deliveryStatus === "FAILED" ? "alert" : "status"}
              className={`space-y-1 rounded-lg border px-4 py-3 text-sm ${
                invitation.deliveryStatus === "FAILED"
                  ? "border-amber-900/60 bg-amber-950/30 text-amber-200"
                  : "border-emerald-900/60 bg-emerald-950/30 text-emerald-200"
              }`}
            >
              <p>Invitation created for {invitation.email}.</p>
              <p>Role: {invitation.role}. Invitation status: {invitation.status}.</p>
              <p>Email delivery status: {invitation.deliveryStatus}.</p>
              {invitation.deliveryStatus === "SENT" && <p>The invitation email was sent.</p>}
              <p>Expires: {formatExpiresAt(invitation.expiresAt)}.</p>
            </div>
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
            <label htmlFor="invitation-email" className="block text-sm font-medium text-slate-300">
              Email address <span className="text-rose-300">*</span>
              <input
                id="invitation-email"
                type="email"
                required
                maxLength={320}
                autoComplete="email"
                autoFocus
                value={email}
                onChange={(event) => { setEmail(event.target.value); setError(null); }}
                disabled={saving}
                placeholder="teammate@example.com"
                className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-3 text-white outline-none transition placeholder:text-slate-600 focus:border-violet-500 disabled:opacity-60"
              />
            </label>
            <p className="-mt-3 text-xs text-slate-500">
              The invitation grants the Member role. The invitation expires after seven days.
            </p>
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
                {saving ? "Creating invitation..." : "Create invitation"}
              </button>
            </footer>
          </form>
        )}
      </section>
    </div>
  );
}

import { useEffect, useRef, useState, type FormEvent } from "react";
import { Eye, EyeOff, KeyRound, ShieldCheck } from "lucide-react";
import { authApi } from "../api/auth";
import { getErrorMessage } from "../api/client";

function validatePassword(password: string): string | null {
  if (Array.from(password).length < 12) return "Use at least 12 characters for your new password.";
  if (new TextEncoder().encode(password).length > 72) return "Your new password must not exceed 72 UTF-8 bytes.";
  return null;
}

export function AccountSettingsPage() {
  const [currentPassword, setCurrentPassword] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const [confirmPassword, setConfirmPassword] = useState("");
  const [showCurrent, setShowCurrent] = useState(false);
  const [showNew, setShowNew] = useState(false);
  const [showConfirm, setShowConfirm] = useState(false);
  const [pending, setPending] = useState(false);
  const [feedback, setFeedback] = useState<{ kind: "success" | "error"; message: string } | null>(null);
  const pendingRef = useRef(false);
  const mountedRef = useRef(false);

  useEffect(() => {
    mountedRef.current = true;
    return () => { mountedRef.current = false; };
  }, []);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (pendingRef.current) return;
    const passwordError = validatePassword(newPassword);
    if (passwordError) {
      setFeedback({ kind: "error", message: passwordError });
      return;
    }
    if (newPassword !== confirmPassword) {
      setFeedback({ kind: "error", message: "The new password and confirmation do not match." });
      return;
    }
    if (newPassword === currentPassword) {
      setFeedback({ kind: "error", message: "Choose a new password that differs from your current password." });
      return;
    }

    pendingRef.current = true;
    setPending(true);
    setFeedback(null);
    try {
      await authApi.changePassword({ currentPassword, newPassword });
      if (mountedRef.current) {
        setCurrentPassword("");
        setNewPassword("");
        setConfirmPassword("");
        setFeedback({ kind: "success", message: "Your password has been changed." });
      }
    } catch (cause) {
      if (mountedRef.current) {
        const status = (cause as { response?: { status?: number } } | null)?.response?.status;
        const message = status === 401
          ? "Your session has expired. Sign in again."
          : status === 429
            ? "Too many unsuccessful attempts. Please wait before trying again."
            : getErrorMessage(cause);
        setFeedback({ kind: "error", message });
      }
    } finally {
      pendingRef.current = false;
      if (mountedRef.current) setPending(false);
    }
  }

  const inputClass = "mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-3 pr-12 text-white outline-none transition placeholder:text-slate-600 focus:border-violet-500 disabled:opacity-60";
  const toggleClass = "absolute right-2 top-1/2 -translate-y-1/2 rounded-md p-2 text-slate-400 hover:bg-slate-800 hover:text-white focus:outline-none focus:ring-2 focus:ring-violet-500";

  return (
    <div className="mx-auto max-w-4xl space-y-8">
      <header>
        <p className="text-sm font-medium text-violet-300">Your account</p>
        <h1 className="mt-1 text-3xl font-bold tracking-tight text-white">Account settings</h1>
        <p className="mt-2 text-sm text-slate-400">Manage your account security and preferences.</p>
      </header>

      <section aria-labelledby="security-heading" className="overflow-hidden rounded-2xl border border-slate-800 bg-slate-900/70">
        <div className="flex items-start gap-4 border-b border-slate-800 px-6 py-5">
          <span className="rounded-xl border border-violet-900/60 bg-violet-950/40 p-2.5 text-violet-300"><ShieldCheck className="h-5 w-5" aria-hidden="true" /></span>
          <div><h2 id="security-heading" className="text-lg font-semibold text-white">Security</h2><p className="mt-1 text-sm text-slate-400">Change the password used to sign in to TeamOS.</p></div>
        </div>
        <form onSubmit={submit} className="space-y-5 p-6">
          {feedback && <p role={feedback.kind === "error" ? "alert" : "status"} className={`rounded-lg border px-4 py-3 text-sm ${feedback.kind === "error" ? "border-rose-900/60 bg-rose-950/40 text-rose-200" : "border-emerald-900/60 bg-emerald-950/30 text-emerald-200"}`}>{feedback.message}</p>}
          <PasswordField id="current-password" label="Current password" value={currentPassword} onChange={setCurrentPassword} visible={showCurrent} toggle={() => setShowCurrent((value) => !value)} disabled={pending} autoComplete="current-password" inputClass={inputClass} toggleClass={toggleClass} />
          <PasswordField id="new-password" label="New password" value={newPassword} onChange={setNewPassword} visible={showNew} toggle={() => setShowNew((value) => !value)} disabled={pending} autoComplete="new-password" inputClass={inputClass} toggleClass={toggleClass} help="At least 12 characters and no more than 72 UTF-8 bytes." />
          <PasswordField id="confirm-password" label="Confirm new password" value={confirmPassword} onChange={setConfirmPassword} visible={showConfirm} toggle={() => setShowConfirm((value) => !value)} disabled={pending} autoComplete="new-password" inputClass={inputClass} toggleClass={toggleClass} />
          <footer className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-800 pt-5">
            <span className="flex items-center gap-2 text-xs text-slate-500"><KeyRound className="h-4 w-4" aria-hidden="true" /> Your current password is required to confirm this change.</span>
            <button type="submit" disabled={pending} className="rounded-lg bg-violet-500 px-5 py-2.5 text-sm font-semibold text-white shadow-lg shadow-violet-950/30 transition hover:bg-violet-400 disabled:cursor-not-allowed disabled:opacity-60">
              {pending ? "Changing password..." : "Change password"}
            </button>
          </footer>
        </form>
      </section>

      <section aria-labelledby="profile-heading" className="rounded-2xl border border-slate-800 bg-slate-900/50 px-6 py-5">
        <h2 id="profile-heading" className="font-semibold text-white">Profile</h2>
        <p className="mt-1 text-sm text-slate-400">Profile editing is not available yet.</p>
      </section>
      <section aria-labelledby="notifications-heading" className="rounded-2xl border border-slate-800 bg-slate-900/50 px-6 py-5">
        <h2 id="notifications-heading" className="font-semibold text-white">Notifications</h2>
        <p className="mt-1 text-sm text-slate-400">Notification preferences are not available yet.</p>
      </section>
      <section aria-labelledby="preferences-heading" className="rounded-2xl border border-slate-800 bg-slate-900/50 px-6 py-5">
        <h2 id="preferences-heading" className="font-semibold text-white">Preferences</h2>
        <p className="mt-1 text-sm text-slate-400">Account preferences are not available yet.</p>
      </section>
    </div>
  );
}

function PasswordField({
  id, label, value, onChange, visible, toggle, disabled, autoComplete, inputClass, toggleClass, help,
}: {
  id: string;
  label: string;
  value: string;
  onChange(value: string): void;
  visible: boolean;
  toggle(): void;
  disabled: boolean;
  autoComplete: "current-password" | "new-password";
  inputClass: string;
  toggleClass: string;
  help?: string;
}) {
  return (
    <div>
      <label htmlFor={id} className="block text-sm font-medium text-slate-300">{label}</label>
      <div className="relative">
        <input id={id} required type={visible ? "text" : "password"} autoComplete={autoComplete} value={value} onChange={(event) => onChange(event.target.value)} disabled={disabled} aria-describedby={help ? `${id}-help` : undefined} className={inputClass} />
        <button type="button" onClick={toggle} disabled={disabled} aria-label={`${visible ? "Hide" : "Show"} ${label.toLowerCase()}`} aria-pressed={visible} className={toggleClass}>
          {visible ? <EyeOff className="h-4 w-4" aria-hidden="true" /> : <Eye className="h-4 w-4" aria-hidden="true" />}
        </button>
      </div>
      {help && <p id={`${id}-help`} className="mt-1 text-xs text-slate-500">{help}</p>}
    </div>
  );
}

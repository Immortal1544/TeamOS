import { useEffect, useRef, useState, type FormEvent } from "react";
import { Eye, EyeOff } from "lucide-react";
import { Link, useNavigate } from "react-router-dom";
import { invitationsApi } from "../api/invitations";
import { useInvitationFlow } from "../invitation/InvitationFlowContext";

type RegistrationState =
  | { status: "idle" | "submitting" | "success" | "unavailable" | "conflict" | "unauthorized" }
  | { status: "error"; message: string };

function responseStatus(cause: unknown) {
  return (cause as { response?: { status?: number } } | null)?.response?.status;
}

function hasHttpResponse(cause: unknown) {
  return !!(cause as { response?: unknown } | null)?.response;
}

function validateRegistration(email: string, password: string) {
  const errors: { email: string | null; password: string | null } = {
    email: null,
    password: null,
  };
  const normalizedEmail = email.trim();

  if (!normalizedEmail) {
    errors.email = "Enter your email address.";
  } else if (normalizedEmail.length > 320
    || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(normalizedEmail)) {
    errors.email = "Enter a valid email address (up to 320 characters).";
  }

  if (!password) {
    errors.password = "Enter a password.";
  } else if (Array.from(password).length < 12) {
    errors.password = "Password must contain at least 12 characters.";
  } else if (new TextEncoder().encode(password).length > 72) {
    errors.password = "Password must not exceed 72 UTF-8 bytes.";
  }

  return errors;
}

export function InvitationRegistrationPage() {
  const navigate = useNavigate();
  const { pendingInvitationToken, clearPendingInvitation } = useInvitationFlow();
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [showPassword, setShowPassword] = useState(false);
  const [fieldErrors, setFieldErrors] = useState<{ email: string | null; password: string | null }>({
    email: null,
    password: null,
  });
  const [registrationState, setRegistrationState] = useState<RegistrationState>({ status: "idle" });
  const submittingRef = useRef(false);
  const requestGenerationRef = useRef(0);
  const mountedRef = useRef(false);
  const pendingTokenRef = useRef(pendingInvitationToken);
  pendingTokenRef.current = pendingInvitationToken;

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      requestGenerationRef.current += 1;
    };
  }, []);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (submittingRef.current) return;

    const token = pendingInvitationToken;
    if (!token) {
      setRegistrationState({ status: "unavailable" });
      return;
    }

    const validationErrors = validateRegistration(email, password);
    setFieldErrors(validationErrors);
    if (validationErrors.email || validationErrors.password) return;

    const normalizedEmail = email.trim();
    submittingRef.current = true;
    setRegistrationState({ status: "submitting" });
    const requestGeneration = ++requestGenerationRef.current;
    const isCurrentRequest = () =>
      mountedRef.current
      && requestGeneration === requestGenerationRef.current
      && pendingTokenRef.current === token;

    try {
      const confirmed = await invitationsApi.register(token, normalizedEmail, password);
      if (!isCurrentRequest()) return;
      if (!confirmed) {
        setRegistrationState({
          status: "error",
          message: "We couldn't confirm account creation. Please try again.",
        });
        return;
      }

      clearPendingInvitation();
      setPassword("");
      setRegistrationState({ status: "success" });
    } catch (cause: unknown) {
      if (!isCurrentRequest()) return;

      const status = responseStatus(cause);
      if (status === 404) {
        clearPendingInvitation();
        setPassword("");
        setRegistrationState({ status: "unavailable" });
      } else if (status === 409) {
        setPassword("");
        setRegistrationState({ status: "conflict" });
      } else if (status === 400) {
        setRegistrationState({
          status: "error",
          message: "Please check the submitted information and password requirements, then try again.",
        });
      } else if (status === 401) {
        setRegistrationState({ status: "unauthorized" });
      } else if (!hasHttpResponse(cause)) {
        setRegistrationState({
          status: "error",
          message: "Unable to reach the server. Check your connection and try again.",
        });
      } else if (status !== undefined && status >= 500) {
        setRegistrationState({
          status: "error",
          message: "The invitation registration service is temporarily unavailable. Please try again.",
        });
      } else {
        setRegistrationState({
          status: "error",
          message: "We couldn't complete registration. Please try again.",
        });
      }
    } finally {
      if (requestGeneration === requestGenerationRef.current) {
        submittingRef.current = false;
        if (mountedRef.current) {
          setRegistrationState((current) =>
            current.status === "submitting" ? { status: "idle" } : current);
        }
      }
    }
  }

  function abandonInvitation() {
    clearPendingInvitation();
    navigate("/", { replace: true });
  }

  const inputClass = "mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-3 text-white outline-none transition placeholder:text-slate-600 focus:border-violet-500 disabled:opacity-60";

  if ((!pendingInvitationToken && registrationState.status !== "success")
    || registrationState.status === "unavailable") {
    return (
      <main className="flex min-h-screen items-center justify-center bg-slate-950 px-6 py-10 text-slate-100">
        <section className="w-full max-w-lg space-y-5 rounded-2xl border border-slate-800 bg-slate-900 p-8">
          <header>
            <p className="text-xs font-semibold uppercase tracking-[0.2em] text-violet-300">Organization invitation</p>
            <h1 className="mt-1 text-2xl font-bold text-white">Registration unavailable</h1>
          </header>
          <p role="alert" className="rounded-lg border border-amber-900/60 bg-amber-950/30 p-4 text-sm text-amber-200">
            This invitation is unavailable. It may be invalid, expired, revoked, or already used.
          </p>
          <Link
            to="/invitations/accept"
            className="inline-flex rounded-lg border border-slate-700 px-4 py-2.5 text-sm font-medium text-slate-200 hover:bg-slate-800"
          >
            Return to invitation
          </Link>
        </section>
      </main>
    );
  }

  if (registrationState.status === "success") {
    return (
      <main className="flex min-h-screen items-center justify-center bg-slate-950 px-6 py-10 text-slate-100">
        <section className="w-full max-w-lg space-y-5 rounded-2xl border border-slate-800 bg-slate-900 p-8">
          <header>
            <p className="text-xs font-semibold uppercase tracking-[0.2em] text-violet-300">Organization invitation</p>
            <h1 className="mt-1 text-2xl font-bold text-white">Account created</h1>
          </header>
          <p role="status" className="rounded-lg border border-emerald-900/60 bg-emerald-950/30 p-4 text-sm text-emerald-200">
            Your account was created and you joined the invited organization. Sign in to continue to TeamOS.
          </p>
          <Link
            to="/login"
            className="inline-flex rounded-lg bg-cyan-500 px-4 py-2.5 text-sm font-semibold text-slate-950 hover:bg-cyan-400"
          >
            Sign in
          </Link>
        </section>
      </main>
    );
  }

  if (registrationState.status === "conflict") {
    return (
      <main className="flex min-h-screen items-center justify-center bg-slate-950 px-6 py-10 text-slate-100">
        <section className="w-full max-w-lg space-y-5 rounded-2xl border border-slate-800 bg-slate-900 p-8">
          <header>
            <p className="text-xs font-semibold uppercase tracking-[0.2em] text-violet-300">Organization invitation</p>
            <h1 className="mt-1 text-2xl font-bold text-white">Registration could not continue</h1>
          </header>
          <p role="alert" className="rounded-lg border border-amber-900/60 bg-amber-950/30 p-4 text-sm text-amber-200">
            This account may already exist, or this invitation cannot be used with the submitted details.
            The invitation is still available in this tab.
          </p>
          <nav aria-label="Invitation next steps" className="flex flex-wrap gap-3">
            <Link
              to="/login"
              className="rounded-lg bg-cyan-500 px-4 py-2.5 text-sm font-semibold text-slate-950 hover:bg-cyan-400"
            >
              Sign in
            </Link>
            <Link
              to="/invitations/accept"
              className="rounded-lg border border-slate-700 px-4 py-2.5 text-sm font-medium text-slate-200 hover:bg-slate-800"
            >
              Return to invitation
            </Link>
          </nav>
          <button
            type="button"
            onClick={abandonInvitation}
            className="text-sm text-slate-400 underline hover:text-white"
          >
            Leave invitation
          </button>
        </section>
      </main>
    );
  }

  return (
    <main className="flex min-h-screen items-center justify-center bg-slate-950 px-6 py-10 text-slate-100">
      <section className="w-full max-w-lg space-y-6 rounded-2xl border border-slate-800 bg-slate-900 p-8">
        <header>
          <Link to="/" className="text-sm text-cyan-400 hover:text-cyan-300">&larr; TeamOS</Link>
          <p className="mt-5 text-xs font-semibold uppercase tracking-[0.2em] text-violet-300">Organization invitation</p>
          <h1 className="mt-1 text-2xl font-bold text-white">Create your account</h1>
          <p className="mt-2 text-sm text-slate-400">Use the email address associated with your invitation.</p>
        </header>

        {registrationState.status === "error" && (
          <p role="alert" className="rounded-lg border border-rose-900/60 bg-rose-950/40 px-4 py-3 text-sm text-rose-200">
            {registrationState.message}
          </p>
        )}
        {registrationState.status === "unauthorized" && (
          <div className="space-y-3">
            <p role="alert" className="rounded-lg border border-amber-900/60 bg-amber-950/30 px-4 py-3 text-sm text-amber-200">
              We couldn't authorize this registration request. Your invitation remains available; retry or sign in to continue.
            </p>
            <Link to="/login" className="inline-flex text-sm font-medium text-cyan-300 hover:text-cyan-200">
              Sign in
            </Link>
          </div>
        )}

        <form
          noValidate
          onSubmit={submit}
          aria-busy={registrationState.status === "submitting"}
          className="space-y-5"
        >
          {registrationState.status === "submitting" && (
            <p role="status" className="text-sm text-slate-300">Creating your account...</p>
          )}
          <div>
            <label htmlFor="invitation-registration-email" className="block text-sm font-medium text-slate-300">
              Email address <span className="text-rose-300">*</span>
            </label>
            <input
              id="invitation-registration-email"
              type="email"
              required
              maxLength={320}
              autoComplete="email"
              value={email}
              onChange={(event) => {
                setEmail(event.target.value);
                setFieldErrors((current) => ({ ...current, email: null }));
                if (registrationState.status === "error" || registrationState.status === "unauthorized") {
                  setRegistrationState({ status: "idle" });
                }
              }}
              disabled={registrationState.status === "submitting"}
              aria-invalid={!!fieldErrors.email}
              aria-describedby={fieldErrors.email ? "invitation-registration-email-error" : undefined}
              className={inputClass}
            />
            {fieldErrors.email && (
              <p id="invitation-registration-email-error" role="alert" className="mt-1 text-sm text-rose-300">
                {fieldErrors.email}
              </p>
            )}
          </div>

          <div>
            <label htmlFor="invitation-registration-password" className="block text-sm font-medium text-slate-300">
              Password <span className="text-rose-300">*</span>
            </label>
            <div className="relative">
              <input
                id="invitation-registration-password"
                type={showPassword ? "text" : "password"}
                required
                autoComplete="new-password"
                value={password}
                onChange={(event) => {
                  setPassword(event.target.value);
                  setFieldErrors((current) => ({ ...current, password: null }));
                  if (registrationState.status === "error" || registrationState.status === "unauthorized") {
                    setRegistrationState({ status: "idle" });
                  }
                }}
                disabled={registrationState.status === "submitting"}
                aria-invalid={!!fieldErrors.password}
                aria-describedby={fieldErrors.password
                  ? "invitation-registration-password-error"
                  : "invitation-registration-password-help"}
                className={`${inputClass} pr-12`}
              />
              <button
                type="button"
                onClick={() => setShowPassword((visible) => !visible)}
                disabled={registrationState.status === "submitting"}
                aria-label={`${showPassword ? "Hide" : "Show"} password`}
                aria-pressed={showPassword}
                className="absolute right-2 top-1/2 -translate-y-1/2 rounded-md p-2 text-slate-400 hover:bg-slate-800 hover:text-white focus:outline-none focus:ring-2 focus:ring-violet-500 disabled:opacity-50"
              >
                {showPassword
                  ? <EyeOff className="h-4 w-4" aria-hidden="true" />
                  : <Eye className="h-4 w-4" aria-hidden="true" />}
              </button>
            </div>
            {fieldErrors.password ? (
              <p id="invitation-registration-password-error" role="alert" className="mt-1 text-sm text-rose-300">
                {fieldErrors.password}
              </p>
            ) : (
              <p id="invitation-registration-password-help" className="mt-1 text-xs text-slate-500">
                At least 12 Unicode characters and no more than 72 UTF-8 bytes.
              </p>
            )}
          </div>

          <button
            type="submit"
            disabled={registrationState.status === "submitting"}
            className="w-full rounded-lg bg-violet-500 px-4 py-3 font-semibold text-white shadow-lg shadow-violet-950/30 transition hover:bg-violet-400 disabled:cursor-not-allowed disabled:opacity-60"
          >
            {registrationState.status === "submitting"
              ? "Creating account..."
              : registrationState.status === "error" || registrationState.status === "unauthorized"
                ? "Try again"
                : "Create account"}
          </button>
        </form>

        <footer className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-800 pt-5">
          <Link to="/invitations/accept" className="text-sm text-slate-300 hover:text-white">
            Return to invitation
          </Link>
          <button
            type="button"
            onClick={abandonInvitation}
            disabled={registrationState.status === "submitting"}
            className="text-sm text-slate-400 underline hover:text-white disabled:opacity-50"
          >
            Leave invitation
          </button>
        </footer>
      </section>
    </main>
  );
}

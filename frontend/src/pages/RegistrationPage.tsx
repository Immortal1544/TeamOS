import { useEffect, useRef, useState, type FormEvent } from "react";
import { Link, Navigate, useNavigate } from "react-router-dom";
import { authApi, type RegistrationRequest } from "../api/auth";
import { getErrorMessage } from "../api/client";
import { useAuth } from "../auth/AuthContext";

function slugFromOrganizationName(name: string) {
  return name.normalize("NFKD")
    .replace(/[\u0300-\u036f]/g, "")
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "")
    .slice(0, 150)
    .replace(/-+$/g, "");
}

function validateRegistration(request: RegistrationRequest): string | null {
  if (!request.email.trim()) return "Enter your email address.";
  if (!request.organizationName || request.organizationName.length > 150) {
    return "Organization name must contain between 1 and 150 characters.";
  }
  if (!request.organizationSlug || request.organizationSlug.length > 150
    || !/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(request.organizationSlug)) {
    return "Use a slug with lowercase letters and numbers separated by single hyphens.";
  }
  if (Array.from(request.password).length < 12) return "Password must contain at least 12 characters.";
  if (new TextEncoder().encode(request.password).length > 72) {
    return "Password must not exceed 72 UTF-8 bytes.";
  }
  return null;
}

export function RegistrationPage() {
  const { login, status, error: authError, clearError } = useAuth();
  const navigate = useNavigate();
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [organizationName, setOrganizationName] = useState("");
  const [organizationSlug, setOrganizationSlug] = useState("");
  const [slugEdited, setSlugEdited] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const submittingRef = useRef(false);
  const mounted = useRef(false);

  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);

  if (status === "authenticated") return <Navigate to="/app" replace />;

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (submittingRef.current) return;

    const request: RegistrationRequest = {
      email: email.trim(),
      password,
      organizationName: organizationName.trim(),
      organizationSlug: organizationSlug.trim().toLowerCase(),
    };
    const validationError = validateRegistration(request);
    if (validationError) {
      setError(validationError);
      return;
    }

    submittingRef.current = true;
    setSubmitting(true);
    setError(null);
    clearError();
    try {
      const csrf = await authApi.csrf();
      await authApi.register(request, csrf);

      // Keep the success location stable if automatic login fails; the login
      // page can then explain that the account exists and allow a manual retry.
      navigate("/login?registered=1", { replace: true });
      await login({ email: request.email, password: request.password });
    } catch (cause) {
      if (mounted.current) setError(getErrorMessage(cause));
    } finally {
      submittingRef.current = false;
      if (mounted.current) setSubmitting(false);
    }
  }

  return (
    <main className="flex min-h-screen items-center justify-center bg-slate-950 px-6 py-10 text-slate-100">
      <form onSubmit={submit} className="w-full max-w-lg space-y-5 rounded-2xl border border-slate-800 bg-slate-900 p-8">
        <div>
          <Link to="/" className="text-sm text-cyan-400">&larr; TeamOS</Link>
          <p className="mt-5 text-xs font-semibold uppercase tracking-[0.2em] text-violet-300">Get started</p>
          <h1 className="mt-1 text-2xl font-bold">Create your TeamOS account</h1>
          <p className="mt-2 text-sm text-slate-400">Your organization will be created with you as its owner.</p>
        </div>

        {(error || authError) && <p role="alert" className="rounded-lg border border-rose-900/60 bg-rose-950/40 px-4 py-3 text-sm text-rose-200">{error ?? authError}</p>}

        <label htmlFor="registration-email" className="block text-sm font-medium text-slate-300">
          Email
          <input
            id="registration-email"
            required
            type="email"
            autoComplete="email"
            maxLength={320}
            value={email}
            onChange={(event) => { setEmail(event.target.value); setError(null); clearError(); }}
            className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2.5 text-white outline-none focus:border-violet-500"
          />
        </label>

        <label htmlFor="registration-password" className="block text-sm font-medium text-slate-300">
          Password
          <input
            id="registration-password"
            required
            type="password"
            autoComplete="new-password"
            minLength={12}
            value={password}
            onChange={(event) => { setPassword(event.target.value); setError(null); clearError(); }}
            className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2.5 text-white outline-none focus:border-violet-500"
          />
          <span className="mt-1 block text-xs text-slate-500">At least 12 characters; at most 72 UTF-8 bytes.</span>
        </label>

        <label htmlFor="organization-name" className="block text-sm font-medium text-slate-300">
          Organization name
          <input
            id="organization-name"
            required
            maxLength={150}
            value={organizationName}
            onChange={(event) => {
              const value = event.target.value;
              setOrganizationName(value);
              if (!slugEdited) setOrganizationSlug(slugFromOrganizationName(value));
              setError(null);
              clearError();
            }}
            placeholder="Acme Studio"
            className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2.5 text-white outline-none focus:border-violet-500"
          />
        </label>

        <label htmlFor="organization-slug" className="block text-sm font-medium text-slate-300">
          Organization slug
          <input
            id="organization-slug"
            required
            maxLength={150}
            pattern="[a-z0-9]+(-[a-z0-9]+)*"
            value={organizationSlug}
            onChange={(event) => {
              setSlugEdited(true);
              setOrganizationSlug(event.target.value.toLowerCase());
              setError(null);
              clearError();
            }}
            placeholder="acme-studio"
            aria-describedby="organization-slug-help"
            className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2.5 text-white outline-none focus:border-violet-500"
          />
          <span id="organization-slug-help" className="mt-1 block text-xs text-slate-500">Lowercase letters and numbers separated by single hyphens.</span>
        </label>

        <button
          type="submit"
          disabled={submitting}
          className="w-full rounded-lg bg-violet-500 px-4 py-3 font-semibold text-white shadow-lg shadow-violet-950/30 transition hover:bg-violet-400 disabled:cursor-not-allowed disabled:opacity-60"
        >
          {submitting ? "Creating account..." : "Create account"}
        </button>
        <p className="text-center text-sm text-slate-400">
          Already have an account? <Link to="/login" className="font-medium text-cyan-400 hover:text-cyan-300">Sign in</Link>
        </p>
      </form>
    </main>
  );
}

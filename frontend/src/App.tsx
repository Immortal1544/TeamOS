import { useState, type FormEvent } from "react";
import { Link, Navigate, Route, Routes } from "react-router-dom";
import { LayoutDashboard } from "lucide-react";
import type { LoginCredentials } from "./api/auth";
import { useAuth } from "./auth/AuthContext";
import { useOrganization } from "./organization/OrganizationContext";

function LandingPage() {
  const { status, error, clearError } = useAuth();
  return (
    <main className="flex min-h-screen items-center justify-center bg-slate-950 px-6 text-slate-100">
      <section className="max-w-xl text-center">
        <LayoutDashboard className="mx-auto mb-6 h-12 w-12 text-cyan-400" />
        <p className="mb-3 text-sm font-semibold uppercase tracking-[0.3em] text-cyan-400">TeamOS</p>
        <h1 className="text-4xl font-bold tracking-tight sm:text-5xl">The operating system for teams.</h1>
        <p className="mt-6 text-lg text-slate-400">The frontend foundation is ready for team workspaces, projects, and AI-assisted workflows.</p>
        {error && <p role="alert" className="mt-5 text-sm text-amber-300">{error} <button onClick={clearError} className="underline">Dismiss</button></p>}
        <Link className="mt-8 inline-block rounded-lg bg-cyan-500 px-5 py-3 font-semibold text-slate-950 hover:bg-cyan-400" to={status === "authenticated" ? "/app" : "/login"}>
          {status === "authenticated" ? "Open TeamOS" : "Sign in"}
        </Link>
      </section>
    </main>
  );
}

function LoginPage() {
  const { login, status, error, clearError } = useAuth();
  const [credentials, setCredentials] = useState<LoginCredentials>({ email: "", password: "" });
  const [submitting, setSubmitting] = useState(false);

  if (status === "authenticated") return <Navigate to="/app" replace />;

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setSubmitting(true);
    try {
      await login(credentials);
    } catch {
      // AuthContext exposes a user-safe error message.
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <main className="flex min-h-screen items-center justify-center bg-slate-950 px-6 text-slate-100">
      <form onSubmit={submit} className="w-full max-w-md space-y-5 rounded-2xl border border-slate-800 bg-slate-900 p-8">
        <div><Link to="/" className="text-sm text-cyan-400">← TeamOS</Link><h1 className="mt-3 text-2xl font-bold">Sign in</h1></div>
        {error && <p role="alert" className="rounded-lg bg-red-950/60 p-3 text-sm text-red-200">{error}</p>}
        <label className="block text-sm text-slate-300">Email<input required type="email" autoComplete="username" value={credentials.email} onChange={(event) => { clearError(); setCredentials({ ...credentials, email: event.target.value }); }} className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-white" /></label>
        <label className="block text-sm text-slate-300">Password<input required type="password" autoComplete="current-password" value={credentials.password} onChange={(event) => { clearError(); setCredentials({ ...credentials, password: event.target.value }); }} className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-white" /></label>
        <button disabled={submitting} className="w-full rounded-lg bg-cyan-500 px-4 py-3 font-semibold text-slate-950 disabled:opacity-60">{submitting ? "Signing in…" : "Sign in"}</button>
      </form>
    </main>
  );
}

function ApplicationShell() {
  const { user, status, error: authError, logout } = useAuth();
  const { organizations, activeOrganization, status: organizationStatus, error: organizationError, selectOrganization } = useOrganization();
  const [logoutError, setLogoutError] = useState<string | null>(null);

  if (status === "loading") return <StatusPage message="Checking your session…" />;
  if (status !== "authenticated" || !user) return <Navigate to="/login" replace />;

  async function signOut() {
    setLogoutError(null);
    try { await logout(); } catch {
  setLogoutError(
    "Sign out failed. You are still signed in. Please try again.",
  );
}

  return (
    <div className="min-h-screen bg-slate-950 text-slate-100">
      <header className="flex flex-wrap items-center justify-between gap-4 border-b border-slate-800 px-6 py-4">
        <Link to="/" className="font-semibold text-cyan-400">TeamOS</Link>
        <div className="flex items-center gap-4">
          <span className="text-sm text-slate-300">{user.email}</span>
          <button onClick={signOut} className="rounded-lg border border-slate-700 px-3 py-2 text-sm hover:bg-slate-800">Sign out</button>
        </div>
      </header>
      <main className="mx-auto max-w-4xl space-y-6 px-6 py-10">
        <div><h1 className="text-3xl font-bold">Workspace</h1><p className="mt-2 text-slate-400">Choose an organization to continue.</p></div>
        {(authError || logoutError) && <p role="alert" className="text-sm text-amber-300">{logoutError ?? authError}</p>}
        {organizationStatus === "loading" && <p className="text-slate-400">Loading organizations…</p>}
        {organizationStatus === "error" && <p role="alert" className="text-red-300">{organizationError}</p>}
        {organizationStatus === "loaded" && organizations.length === 0 && <p className="rounded-xl border border-slate-800 p-5 text-slate-400">No organizations are available for this account.</p>}
        {organizations.length > 0 && <label className="block max-w-md text-sm text-slate-300">Active organization
          <select value={activeOrganization?.id ?? ""} onChange={(event) => selectOrganization(event.target.value)} className="mt-2 block w-full rounded-lg border border-slate-700 bg-slate-900 px-3 py-3 text-white">
            <option value="">Select an organization</option>
            {organizations.map((organization) => <option key={organization.id} value={organization.id}>{organization.name} · {organization.role}</option>)}
          </select>
        </label>}
        {activeOrganization && <section className="rounded-xl border border-slate-800 bg-slate-900 p-5"><h2 className="text-xl font-semibold">{activeOrganization.name}</h2><p className="mt-1 text-sm text-slate-400">Organization selected. Workspace features will appear here.</p></section>}
      </main>
    </div>
  );
}

function StatusPage({ message }: { message: string }) {
  return <main className="flex min-h-screen items-center justify-center bg-slate-950 text-slate-300" role="status">{message}</main>;
}

function App() {
  const { status } = useAuth();
  if (status === "loading") return <StatusPage message="Loading TeamOS…" />;
  return <Routes>
    <Route path="/" element={<LandingPage />} />
    <Route path="/login" element={<LoginPage />} />
    <Route path="/app" element={<ApplicationShell />} />
    <Route path="*" element={<Navigate to="/" replace />} />
  </Routes>;
}

export default App;

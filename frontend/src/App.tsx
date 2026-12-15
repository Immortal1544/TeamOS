import { useState, type FormEvent } from "react";
import { Link, Navigate, Outlet, Route, Routes, useParams, useSearchParams } from "react-router-dom";
import { LayoutDashboard } from "lucide-react";
import type { LoginCredentials } from "./api/auth";
import { useAuth } from "./auth/AuthContext";
import { useInvitationFlow } from "./invitation/InvitationFlowContext";
import { ApplicationLayout } from "./components/layout/ApplicationLayout";
import { ActivityPage, DashboardPage, WorkspacePage } from "./pages/DashboardPage";
import { InvitationPreviewPage } from "./pages/InvitationPreviewPage";
import { InvitationRegistrationPage } from "./pages/InvitationRegistrationPage";
import { ProjectTasksPage } from "./pages/ProjectTasksPage";
import { RegistrationPage } from "./pages/RegistrationPage";
import { OrganizationMembersPage } from "./pages/OrganizationMembersPage";
import { AccountSettingsPage } from "./pages/AccountSettingsPage";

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
  const { pendingInvitationToken } = useInvitationFlow();
  const [searchParams] = useSearchParams();
  const [credentials, setCredentials] = useState<LoginCredentials>({ email: "", password: "" });
  const [submitting, setSubmitting] = useState(false);

  if (status === "authenticated") {
    return <Navigate to={pendingInvitationToken ? "/invitations/accept" : "/app"} replace />;
  }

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
        {searchParams.get("registered") === "1" && <p role="status" className="rounded-lg border border-emerald-900/60 bg-emerald-950/30 p-3 text-sm text-emerald-200">Your account was created. Sign in to continue.</p>}
        {error && <p role="alert" className="rounded-lg bg-red-950/60 p-3 text-sm text-red-200">{error}</p>}
        <label className="block text-sm text-slate-300">Email<input required type="email" autoComplete="username" value={credentials.email} onChange={(event) => { clearError(); setCredentials({ ...credentials, email: event.target.value }); }} className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-white" /></label>
        <label className="block text-sm text-slate-300">Password<input required type="password" autoComplete="current-password" value={credentials.password} onChange={(event) => { clearError(); setCredentials({ ...credentials, password: event.target.value }); }} className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-white" /></label>
        <button disabled={submitting} className="w-full rounded-lg bg-cyan-500 px-4 py-3 font-semibold text-slate-950 disabled:opacity-60">{submitting ? "Signing in…" : "Sign in"}</button>
        <p className="text-center text-sm text-slate-400">New to TeamOS? <Link to="/register" className="font-medium text-violet-300 hover:text-violet-200">Sign up</Link></p>
      </form>
    </main>
  );
}

function ProtectedApplication() {
  const { status, user } = useAuth();
  if (status !== "authenticated" || !user) return <Navigate to="/login" replace />;
  return <Outlet />;
}

function WorkspaceRoute() {
  const { workspaceId } = useParams();
  return workspaceId ? <WorkspacePage workspaceId={workspaceId} /> : <Navigate to="/app" replace />;
}

function ProjectTasksRoute() {
  const { workspaceId, projectId } = useParams();
  if (!workspaceId || !projectId) return <Navigate to="/app" replace />;
  return <ProjectTasksPage workspaceId={workspaceId} projectId={projectId} />;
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
    <Route path="/register" element={<RegistrationPage />} />
    <Route path="/invitations/accept" element={<InvitationPreviewPage />} />
    <Route path="/invitations/register" element={<InvitationRegistrationPage />} />
    <Route path="/app" element={<ProtectedApplication />}>
      <Route element={<ApplicationLayout />}>
        <Route index element={<DashboardPage />} />
        <Route path="activity" element={<ActivityPage />} />
        <Route path="members" element={<OrganizationMembersPage />} />
        <Route path="settings" element={<AccountSettingsPage />} />
        <Route path="workspaces/:workspaceId" element={<WorkspaceRoute />} />
        <Route path="workspaces/:workspaceId/projects/:projectId" element={<ProjectTasksRoute />} />
      </Route>
    </Route>
    <Route path="*" element={<Navigate to="/" replace />} />
  </Routes>;
}

export default App;

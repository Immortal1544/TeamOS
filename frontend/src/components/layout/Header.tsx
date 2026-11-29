import { useState } from "react";
import { useAuth } from "../../auth/AuthContext";
import { useOrganization } from "../../organization/OrganizationContext";
import { NotificationCenter } from "../notifications/NotificationCenter";

export function Header() {
  const { user, logout, error: authError } = useAuth();
  const { organizations, activeOrganization, status, error, selectOrganization } = useOrganization();
  const [signOutError, setSignOutError] = useState<string | null>(null);

  async function signOut() {
    setSignOutError(null);
    try {
      await logout();
    } catch {
      setSignOutError("Sign out failed. You are still signed in. Please try again.");
    }
  }

  return (
    <header className="flex flex-wrap items-center justify-between gap-4 border-b border-slate-800 bg-slate-950/80 px-5 py-4 md:px-8">
      <div className="flex min-w-0 flex-1 items-center gap-4">
        <label className="sr-only" htmlFor="active-organization">Active organization</label>
        <select
          id="active-organization"
          aria-label="Active organization"
          disabled={status !== "loaded" || organizations.length === 0}
          value={activeOrganization?.id ?? ""}
          onChange={(event) => selectOrganization(event.target.value)}
          className="max-w-xs rounded-lg border border-slate-700 bg-slate-900 px-3 py-2 text-sm text-white disabled:opacity-60"
        >
          <option value="">{status === "loading" ? "Loading organizations…" : "Select organization"}</option>
          {organizations.map((organization) => (
            <option key={organization.id} value={organization.id}>{organization.name} · {organization.role}</option>
          ))}
        </select>
        {status === "error" && <span role="alert" className="text-sm text-red-300">{error}</span>}
      </div>
      <div className="flex items-center gap-4">
        <NotificationCenter organizationId={activeOrganization?.id ?? null} />
        <span className="max-w-48 truncate text-sm text-slate-300">{user?.email}</span>
        <button onClick={signOut} className="rounded-lg border border-slate-700 px-3 py-2 text-sm text-slate-200 hover:bg-slate-800">Sign out</button>
      </div>
      {(signOutError || authError) && <p role="alert" className="basis-full text-sm text-amber-300">{signOutError ?? authError}</p>}
    </header>
  );
}

import { Layers3 } from "lucide-react";
import { NavLink } from "react-router-dom";
import { useOrganization } from "../../organization/OrganizationContext";
import { useWorkspaceOverview } from "../../workspace/WorkspaceOverviewContext";

const workspaceLinkClass = ({ isActive }: { isActive: boolean }) =>
  `flex items-center rounded-lg px-3 py-2 text-sm transition ${isActive ? "bg-slate-800 text-cyan-300" : "text-slate-400 hover:bg-slate-900 hover:text-white"}`;

export function WorkspaceNavigation() {
  const { activeOrganization } = useOrganization();
  const { workspaces, status, error } = useWorkspaceOverview();

  return (
    <section className="mt-8" aria-label="Workspaces">
      <div className="mb-2 flex items-center gap-2 px-3 text-xs font-semibold uppercase tracking-wider text-slate-500">
        <Layers3 className="h-4 w-4" /> Workspaces
      </div>
      {!activeOrganization && <p className="px-3 py-2 text-sm text-slate-500">Select an organization</p>}
      {activeOrganization && status === "loading" && <p role="status" className="px-3 py-2 text-sm text-slate-500">Loading…</p>}
      {activeOrganization && status === "error" && <p role="alert" className="px-3 py-2 text-sm text-red-300">{error}</p>}
      {activeOrganization && status === "loaded" && workspaces.length === 0 && <p className="px-3 py-2 text-sm text-slate-500">No workspaces yet</p>}
      {activeOrganization && status === "loaded" && workspaces.map((workspace) => (
        <NavLink key={workspace.id} to={`/app/workspaces/${workspace.id}`} className={workspaceLinkClass}>
          <span className="truncate">{workspace.name}</span>
        </NavLink>
      ))}
    </section>
  );
}

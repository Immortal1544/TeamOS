import { Layers3, Plus } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { NavLink } from "react-router-dom";
import { useOrganization } from "../../organization/OrganizationContext";
import { useWorkspaceOverview } from "../../workspace/WorkspaceOverviewContext";
import { CreateWorkspaceModal } from "./CreateWorkspaceModal";

const workspaceLinkClass = ({ isActive }: { isActive: boolean }) =>
  `flex items-center rounded-lg px-3 py-2 text-sm transition ${isActive ? "bg-slate-800 text-cyan-300" : "text-slate-400 hover:bg-slate-900 hover:text-white"}`;

export function WorkspaceNavigation() {
  const { activeOrganization } = useOrganization();
  const { workspaces, projectsByWorkspace, status, error, createWorkspace } = useWorkspaceOverview();
  const [dialogOrganizationId, setDialogOrganizationId] = useState<string | null>(null);
  const dialogOrganizationRef = useRef<string | null>(null);
  const createButtonRef = useRef<HTMLButtonElement>(null);
  const returnFocusToRef = useRef<HTMLElement | null>(null);
  const canManageWorkspaces = activeOrganization?.role === "OWNER" || activeOrganization?.role === "ADMIN";

  useEffect(() => {
    if (dialogOrganizationRef.current
      && (dialogOrganizationRef.current !== activeOrganization?.id || !canManageWorkspaces)) {
      dialogOrganizationRef.current = null;
      returnFocusToRef.current = null;
      setDialogOrganizationId(null);
    }
  }, [activeOrganization?.id, canManageWorkspaces]);

  function closeDialog(targetOrganizationId: string) {
    if (dialogOrganizationRef.current !== targetOrganizationId) return;
    dialogOrganizationRef.current = null;
    returnFocusToRef.current = null;
    setDialogOrganizationId(null);
  }

  const dialogIsOpen = !!activeOrganization
    && canManageWorkspaces
    && dialogOrganizationId === activeOrganization.id;

  return (
    <section className="mt-8" aria-label="Workspaces">
      <div className="mb-2 flex items-center gap-2 px-3 text-xs font-semibold uppercase tracking-wider text-slate-500">
        <Layers3 className="h-4 w-4" /> Workspaces
      </div>
      {activeOrganization && canManageWorkspaces && <button
        ref={createButtonRef}
        type="button"
        onClick={() => {
          returnFocusToRef.current = createButtonRef.current;
          dialogOrganizationRef.current = activeOrganization.id;
          setDialogOrganizationId(activeOrganization.id);
        }}
        className="mb-3 flex w-full items-center gap-2 rounded-lg border border-slate-800 px-3 py-2 text-left text-sm font-medium text-violet-300 transition hover:border-violet-500/50 hover:bg-slate-900 hover:text-violet-200"
      >
        <Plus className="h-4 w-4" aria-hidden="true" /> Create workspace
      </button>}
      {!activeOrganization && <p className="px-3 py-2 text-sm text-slate-500">Select an organization</p>}
      {activeOrganization && status === "loading" && <p role="status" className="px-3 py-2 text-sm text-slate-500">Loading…</p>}
      {activeOrganization && status === "error" && <p role="alert" className="px-3 py-2 text-sm text-red-300">{error}</p>}
      {activeOrganization && status === "loaded" && workspaces.length === 0 && <p className="px-3 py-2 text-sm text-slate-500">No workspaces yet</p>}
      {activeOrganization && status === "loaded" && workspaces.map((workspace) => (
        <div key={workspace.id} className="mb-1">
          <NavLink to={`/app/workspaces/${workspace.id}`} className={workspaceLinkClass}>
            <span className="truncate">{workspace.name}</span>
          </NavLink>
          <div className="ml-4 mt-1 border-l border-slate-800 pl-2">
            {(projectsByWorkspace[workspace.id] ?? []).map((project) => (
              <NavLink key={project.id} to={`/app/workspaces/${workspace.id}/projects/${project.id}`} className={({ isActive }) => `block truncate rounded-md px-3 py-1.5 text-xs transition ${isActive ? "text-violet-300" : "text-slate-500 hover:text-slate-200"}`}>
                {project.name}
              </NavLink>
            ))}
          </div>
        </div>
      ))}
      {dialogIsOpen && activeOrganization && <CreateWorkspaceModal
        key={activeOrganization.id}
        onClose={() => closeDialog(activeOrganization.id)}
        onCreate={(name) => createWorkspace(activeOrganization.id, name)}
        returnFocusTo={returnFocusToRef.current}
      />}
    </section>
  );
}

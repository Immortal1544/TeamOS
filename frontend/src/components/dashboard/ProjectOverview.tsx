import { FolderKanban, Layers3, Plus } from "lucide-react";
import { useCallback, useEffect, useRef, useState, type ReactNode } from "react";
import { Link } from "react-router-dom";
import type { CreateProjectRequest } from "../../api/projects";
import { useOrganization } from "../../organization/OrganizationContext";
import { useWorkspaceOverview } from "../../workspace/WorkspaceOverviewContext";
import { CreateProjectModal } from "./CreateProjectModal";

interface ProjectDialogTarget {
  organizationId: string;
  workspaceId: string;
}

export function ProjectOverview({ workspaceId }: { workspaceId?: string }) {
  const { activeOrganization } = useOrganization();
  const { workspaces, projectsByWorkspace, status, error, createProject } = useWorkspaceOverview();
  const [dialogTarget, setDialogTarget] = useState<ProjectDialogTarget | null>(null);
  const dialogTargetRef = useRef<ProjectDialogTarget | null>(null);
  const returnFocusToRef = useRef<HTMLElement | null>(null);
  const canManageProjects = activeOrganization?.role === "OWNER" || activeOrganization?.role === "ADMIN";

  const visibleWorkspaces = workspaceId
    ? workspaces.filter((workspace) => workspace.id === workspaceId)
    : workspaces;
  const isTargetCurrent = useCallback((target: ProjectDialogTarget) =>
    activeOrganization?.id === target.organizationId
    && canManageProjects
    && (!workspaceId || workspaceId === target.workspaceId)
    && workspaces.some((workspace) => workspace.id === target.workspaceId),
  [activeOrganization?.id, canManageProjects, workspaceId, workspaces]);

  useEffect(() => {
    if (dialogTarget && !isTargetCurrent(dialogTarget)) {
      dialogTargetRef.current = null;
      returnFocusToRef.current = null;
      setDialogTarget(null);
    }
  }, [isTargetCurrent, dialogTarget]);

  const dialogIsOpen = !!dialogTarget && isTargetCurrent(dialogTarget);

  if (!activeOrganization) return <EmptyState message="Select an organization to view its projects." />;
  if (status === "loading") return <InfoState>Loading workspaces and projects…</InfoState>;
  if (status === "error") return <InfoState error>{error}</InfoState>;
  if (workspaces.length === 0) return <EmptyState message="This organization has no workspaces yet." />;

  if (workspaceId && visibleWorkspaces.length === 0) {
    return <InfoState error>That workspace is not available in the active organization.</InfoState>;
  }

  function closeDialog(target: ProjectDialogTarget) {
    if (dialogTargetRef.current?.organizationId !== target.organizationId
      || dialogTargetRef.current.workspaceId !== target.workspaceId) return;
    dialogTargetRef.current = null;
    returnFocusToRef.current = null;
    setDialogTarget(null);
  }

  async function submitProject(target: ProjectDialogTarget, request: CreateProjectRequest) {
    if (!isTargetCurrent(target)) {
      throw new Error("The organization or workspace changed. Reopen the form in the current workspace.");
    }
    return createProject(target.organizationId, target.workspaceId, request);
  }

  return (
    <section aria-labelledby="project-overview-title" className="space-y-5">
      <div>
        <p className="text-sm font-medium text-cyan-400">{activeOrganization.name}</p>
        <h1 id="project-overview-title" className="mt-1 text-2xl font-bold text-white">
          {workspaceId ? visibleWorkspaces[0].name : "Project overview"}
        </h1>
        <p className="mt-2 text-sm text-slate-400">Workspaces and their projects</p>
      </div>
      <div className="grid gap-5 xl:grid-cols-2">
        {visibleWorkspaces.map((workspace) => {
          const projects = projectsByWorkspace[workspace.id] ?? [];
          return (
            <article key={workspace.id} className="rounded-xl border border-slate-800 bg-slate-900/70">
              <header className="flex items-center justify-between border-b border-slate-800 px-5 py-4">
                <h2 className="flex min-w-0 items-center gap-2 font-semibold text-white">
                  <Layers3 className="h-4 w-4 shrink-0 text-cyan-400" />
                  <Link to={`/app/workspaces/${workspace.id}`} className="truncate hover:text-cyan-300">{workspace.name}</Link>
                </h2>
                <div className="flex shrink-0 items-center gap-3">
                  <span className="text-xs text-slate-500">{projects.length} {projects.length === 1 ? "project" : "projects"}</span>
                  {canManageProjects && <button
                    type="button"
                    onClick={(event) => {
                      const target = { organizationId: activeOrganization.id, workspaceId: workspace.id };
                      returnFocusToRef.current = event.currentTarget;
                      dialogTargetRef.current = target;
                      setDialogTarget(target);
                    }}
                    aria-label={`Create project in ${workspace.name}`}
                    className="inline-flex items-center gap-1.5 rounded-md border border-slate-700 px-2.5 py-1.5 text-xs font-medium text-violet-300 transition hover:border-violet-500/50 hover:bg-slate-800 hover:text-violet-200"
                  >
                    <Plus className="h-3.5 w-3.5" aria-hidden="true" /> Create project
                  </button>}
                </div>
              </header>
              {projects.length === 0 ? (
                <p className="px-5 py-6 text-sm text-slate-500">No projects in this workspace yet.</p>
              ) : (
                <ul className="divide-y divide-slate-800">
                  {projects.map((project) => (
                    <li key={project.id} className="flex gap-3 px-5 py-4">
                      <FolderKanban className="mt-0.5 h-4 w-4 shrink-0 text-slate-500" />
                      <div className="min-w-0">
                        <h3 className="truncate text-sm font-medium text-slate-100"><Link to={`/app/workspaces/${workspace.id}/projects/${project.id}`} className="hover:text-violet-300">{project.name}</Link></h3>
                        {project.description && <p className="mt-1 line-clamp-2 text-sm text-slate-400">{project.description}</p>}
                      </div>
                    </li>
                  ))}
                </ul>
              )}
            </article>
          );
        })}
      </div>
      {dialogIsOpen && dialogTarget && <CreateProjectModal
        key={`${dialogTarget.organizationId}/${dialogTarget.workspaceId}`}
        onClose={() => closeDialog(dialogTarget)}
        onCreate={(request) => submitProject(dialogTarget, request)}
        returnFocusTo={returnFocusToRef.current}
      />}
    </section>
  );
}

function EmptyState({ message }: { message: string }) {
  return <div className="rounded-xl border border-dashed border-slate-700 px-6 py-10 text-center text-sm text-slate-400">{message}</div>;
}

function InfoState({ children, error = false }: { children: ReactNode; error?: boolean }) {
  return <p role={error ? "alert" : "status"} className={error ? "rounded-lg bg-red-950/40 p-4 text-sm text-red-300" : "p-4 text-sm text-slate-400"}>{children}</p>;
}

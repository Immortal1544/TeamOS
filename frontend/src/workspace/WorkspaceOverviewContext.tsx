import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { getErrorMessage } from "../api/client";
import { projectsApi, type Project } from "../api/projects";
import { workspacesApi, type Workspace } from "../api/workspaces";
import { useOrganization } from "../organization/OrganizationContext";

interface WorkspaceOverviewValue {
  workspaces: Workspace[];
  projectsByWorkspace: Record<string, Project[]>;
  status: "idle" | "loading" | "loaded" | "error";
  error: string | null;
}

const WorkspaceOverviewContext = createContext<WorkspaceOverviewValue | null>(null);

export function WorkspaceOverviewProvider({ children }: { children: ReactNode }) {
  const { activeOrganization } = useOrganization();
  const organizationId = activeOrganization?.id ?? null;
  const [data, setData] = useState<WorkspaceOverviewValue & { organizationId: string | null }>({
    organizationId: null,
    workspaces: [],
    projectsByWorkspace: {},
    status: "idle",
    error: null,
  });

  useEffect(() => {
    let active = true;
    if (!organizationId) {
      setData({ organizationId: null, workspaces: [], projectsByWorkspace: {}, status: "idle", error: null });
      return () => { active = false; };
    }

    setData({ organizationId, workspaces: [], projectsByWorkspace: {}, status: "loading", error: null });
    void workspacesApi.list(organizationId).then(async (workspaces) => {
      const projectLists = await Promise.all(
        workspaces.map((workspace) => projectsApi.list(organizationId, workspace.id)),
      );
      if (active) {
        setData({
          organizationId,
          workspaces,
          projectsByWorkspace: Object.fromEntries(
            workspaces.map((workspace, index) => [workspace.id, projectLists[index]]),
          ),
          status: "loaded",
          error: null,
        });
      }
    }).catch((cause: unknown) => {
      if (active) {
        setData({ organizationId, workspaces: [], projectsByWorkspace: {}, status: "error", error: getErrorMessage(cause) });
      }
    });
    return () => { active = false; };
  }, [organizationId]);

  const currentData = data.organizationId === organizationId
    ? data
    : {
        organizationId,
        workspaces: [],
        projectsByWorkspace: {},
        status: organizationId ? "loading" as const : "idle" as const,
        error: null,
      };
  const value = useMemo<WorkspaceOverviewValue>(() => ({
    workspaces: currentData.workspaces,
    projectsByWorkspace: currentData.projectsByWorkspace,
    status: currentData.status,
    error: currentData.error,
  }), [currentData]);

  return <WorkspaceOverviewContext.Provider value={value}>{children}</WorkspaceOverviewContext.Provider>;
}

export function useWorkspaceOverview() {
  const context = useContext(WorkspaceOverviewContext);
  if (!context) throw new Error("useWorkspaceOverview must be used within WorkspaceOverviewProvider");
  return context;
}

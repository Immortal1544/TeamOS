import { createContext, useCallback, useContext, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { getErrorMessage } from "../api/client";
import { projectsApi, type CreateProjectRequest, type Project } from "../api/projects";
import { workspacesApi, type Workspace } from "../api/workspaces";
import { useOrganization } from "../organization/OrganizationContext";

interface WorkspaceOverviewValue {
  workspaces: Workspace[];
  projectsByWorkspace: Record<string, Project[]>;
  status: "idle" | "loading" | "loaded" | "error";
  error: string | null;
  createWorkspace(organizationId: string, name: string): Promise<Workspace>;
  createProject(organizationId: string, workspaceId: string, request: CreateProjectRequest): Promise<Project>;
}

type WorkspaceOverviewState = Omit<WorkspaceOverviewValue, "createWorkspace" | "createProject"> & {
  organizationId: string | null;
};

const WorkspaceOverviewContext = createContext<WorkspaceOverviewValue | null>(null);

export function WorkspaceOverviewProvider({ children }: { children: ReactNode }) {
  const { activeOrganization } = useOrganization();
  const organizationId = activeOrganization?.id ?? null;
  const currentOrganizationId = useRef(organizationId);
  const organizationGeneration = useRef(0);
  const workspaceRefreshGenerations = useRef(new Map<string, number>());
  const [refreshVersion, setRefreshVersion] = useState(0);
  const [data, setData] = useState<WorkspaceOverviewState>({
    organizationId: null,
    workspaces: [],
    projectsByWorkspace: {},
    status: "idle",
    error: null,
  });
  const dataRef = useRef(data);
  dataRef.current = data;

  useLayoutEffect(() => {
    if (currentOrganizationId.current !== organizationId) {
      organizationGeneration.current += 1;
    }
    currentOrganizationId.current = organizationId;
  }, [organizationId]);

  const createWorkspace = useCallback(async (targetOrganizationId: string, name: string) => {
    if (currentOrganizationId.current !== targetOrganizationId) {
      throw new Error("The active organization changed. Select it again before creating a workspace.");
    }
    const normalizedName = name.trim();
    if (!normalizedName || normalizedName.length > 150) {
      throw new Error("Workspace name must contain between 1 and 150 characters.");
    }

    const workspace = await workspacesApi.create(targetOrganizationId, { name: normalizedName });
    if (currentOrganizationId.current === targetOrganizationId) {
      setRefreshVersion((version) => version + 1);
    }
    return workspace;
  }, []);

  const createProject = useCallback(async (
    targetOrganizationId: string,
    targetWorkspaceId: string,
    request: CreateProjectRequest,
  ) => {
    const targetOrganizationGeneration = organizationGeneration.current;
    const isTargetOrganizationCurrent = () =>
      currentOrganizationId.current === targetOrganizationId
      && organizationGeneration.current === targetOrganizationGeneration;
    const isTargetScopeCurrent = () =>
      isTargetOrganizationCurrent()
      && dataRef.current.organizationId === targetOrganizationId
      && dataRef.current.status === "loaded"
      && dataRef.current.workspaces.some((workspace) => workspace.id === targetWorkspaceId);

    if (!isTargetScopeCurrent()) {
      throw new Error("The selected workspace is no longer available. Refresh and try again.");
    }

    const normalizedName = request.name.trim();
    const normalizedDescription = request.description?.trim() || null;
    if (!normalizedName || normalizedName.length > 150) {
      throw new Error("Project name must contain between 1 and 150 characters.");
    }
    if (normalizedDescription && normalizedDescription.length > 10_000) {
      throw new Error("Project description must not exceed 10000 characters.");
    }

    const project = await projectsApi.create(targetOrganizationId, targetWorkspaceId, {
      name: normalizedName,
      description: normalizedDescription,
    });
    if (project.organizationId !== targetOrganizationId || project.workspaceId !== targetWorkspaceId) {
      throw new Error("The server returned a project outside the selected workspace.");
    }
    if (!isTargetOrganizationCurrent()) return project;
    if (
      dataRef.current.organizationId !== targetOrganizationId
      || dataRef.current.status !== "loaded"
      || !dataRef.current.workspaces.some((workspace) => workspace.id === targetWorkspaceId)
    ) {
      // Another same-organization overview refresh may have temporarily cleared
      // its workspace data. Start a fresh load so this committed project appears.
      setRefreshVersion((version) => version + 1);
      return project;
    }

    const refreshKey = `${targetOrganizationId}/${targetWorkspaceId}`;
    const refreshGeneration = (workspaceRefreshGenerations.current.get(refreshKey) ?? 0) + 1;
    workspaceRefreshGenerations.current.set(refreshKey, refreshGeneration);
    setData((current) => {
      if (
        current.organizationId !== targetOrganizationId
        || currentOrganizationId.current !== targetOrganizationId
        || !current.workspaces.some((workspace) => workspace.id === targetWorkspaceId)
      ) return current;
      const projects = current.projectsByWorkspace[targetWorkspaceId] ?? [];
      return {
        ...current,
        projectsByWorkspace: {
          ...current.projectsByWorkspace,
          [targetWorkspaceId]: projects.some((item) => item.id === project.id)
            ? projects
            : [...projects, project],
        },
      };
    });

    // The create response makes the project visible immediately. Reconcile that
    // workspace's list in the background without letting stale scopes overwrite it.
    void projectsApi.list(targetOrganizationId, targetWorkspaceId).then((projects) => {
      if (
        !isTargetScopeCurrent()
        || workspaceRefreshGenerations.current.get(refreshKey) !== refreshGeneration
      ) return;
      setData((current) => {
        if (
          current.organizationId !== targetOrganizationId
          || currentOrganizationId.current !== targetOrganizationId
          || !current.workspaces.some((workspace) => workspace.id === targetWorkspaceId)
          || workspaceRefreshGenerations.current.get(refreshKey) !== refreshGeneration
        ) return current;
        return {
          ...current,
          projectsByWorkspace: { ...current.projectsByWorkspace, [targetWorkspaceId]: projects },
        };
      });
    }).catch(() => {
      // Keep the successfully-created project from the POST response visible.
    });

    return project;
  }, []);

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
  }, [organizationId, refreshVersion]);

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
    createWorkspace,
    createProject,
  }), [currentData, createWorkspace, createProject]);

  return <WorkspaceOverviewContext.Provider value={value}>{children}</WorkspaceOverviewContext.Provider>;
}

export function useWorkspaceOverview() {
  const context = useContext(WorkspaceOverviewContext);
  if (!context) throw new Error("useWorkspaceOverview must be used within WorkspaceOverviewProvider");
  return context;
}

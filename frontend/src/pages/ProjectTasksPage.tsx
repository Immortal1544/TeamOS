import { useEffect, useMemo, useRef, useState } from "react";
import axios from "axios";
import { ArrowLeft, LayoutGrid, List, Plus, Search } from "lucide-react";
import { Link } from "react-router-dom";
import { tasksApi, type CreateTaskRequest, type Task, type TaskStatus, type UpdateTaskRequest } from "../api/tasks";
import { getErrorMessage } from "../api/client";
import { CreateTaskModal } from "../components/tasks/CreateTaskModal";
import { TaskBoard } from "../components/tasks/TaskBoard";
import { TaskDetailsPanel } from "../components/tasks/TaskDetailsPanel";
import { TaskList, type TaskSort } from "../components/tasks/TaskList";
import { nextTaskPosition } from "../components/tasks/taskPresentation";
import { useOrganization } from "../organization/OrganizationContext";
import { useWorkspaceOverview } from "../workspace/WorkspaceOverviewContext";

type ViewMode = "board" | "list";
interface TaskState {
  scopeKey: string | null;
  tasks: Task[];
  status: "idle" | "loading" | "loaded" | "error";
  error: string | null;
}

interface TaskConflictState {
  taskId: string;
  latestTask: Task | null;
  loading: boolean;
  error: string | null;
}

export function ProjectTasksPage({ workspaceId, projectId }: { workspaceId: string; projectId: string }) {
  const { activeOrganization } = useOrganization();
  const { workspaces, projectsByWorkspace, status: overviewStatus, error: overviewError } = useWorkspaceOverview();
  const organizationId = activeOrganization?.id ?? null;
  const scopeKey = organizationId ? `${organizationId}/${workspaceId}/${projectId}` : null;
  const project = projectsByWorkspace[workspaceId]?.find((candidate) => candidate.id === projectId);
  const canManage = activeOrganization?.role === "OWNER" || activeOrganization?.role === "ADMIN";

  const [taskState, setTaskState] = useState<TaskState>({ scopeKey: null, tasks: [], status: "idle", error: null });
  const [view, setView] = useState<ViewMode>("board");
  const [search, setSearch] = useState("");
  const [sort, setSort] = useState<TaskSort>("updatedAt");
  const [selectedTaskId, setSelectedTaskId] = useState<string | null>(null);
  const [createDialogScope, setCreateDialogScope] = useState<string | null>(null);
  const createTrigger = useRef<HTMLButtonElement>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [conflictState, setConflictState] = useState<TaskConflictState | null>(null);
  const [updatingIds, setUpdatingIds] = useState<Set<string>>(new Set());
  const currentScope = useRef(scopeKey);
  currentScope.current = scopeKey;
  const currentSelection = useRef(selectedTaskId);
  currentSelection.current = selectedTaskId;

  useEffect(() => {
    let active = true;
    setSelectedTaskId(null);
    setCreateDialogScope(null);
    setActionError(null);
    setConflictState(null);
    setUpdatingIds(new Set());
    if (!organizationId || !scopeKey) {
      setTaskState({ scopeKey: null, tasks: [], status: "idle", error: null });
      return () => { active = false; };
    }

    setTaskState({ scopeKey, tasks: [], status: "loading", error: null });
    void tasksApi.list(organizationId, workspaceId, projectId).then((tasks) => {
      if (active) setTaskState({ scopeKey, tasks, status: "loaded", error: null });
    }).catch((cause: unknown) => {
      if (active) setTaskState({ scopeKey, tasks: [], status: "error", error: getErrorMessage(cause) });
    });
    return () => {
      active = false;
      if (currentScope.current === scopeKey) currentScope.current = null;
    };
  }, [organizationId, workspaceId, projectId, scopeKey]);

  const currentState = taskState.scopeKey === scopeKey
    ? taskState
    : { scopeKey, tasks: [], status: scopeKey ? "loading" as const : "idle" as const, error: null };
  const tasks = currentState.tasks;
  const selectedTask = tasks.find((task) => task.id === selectedTaskId) ?? null;

  const visibleTasks = useMemo(() => {
    const query = search.trim().toLowerCase();
    const filtered = tasks.filter((task) => !query || [task.title, task.description ?? "", task.assigneeId ?? ""].some((field) => field.toLowerCase().includes(query)));
    const priorityRank = { URGENT: 0, HIGH: 1, MEDIUM: 2, LOW: 3 };
    return [...filtered].sort((left, right) => {
      if (sort === "title") return left.title.localeCompare(right.title);
      if (sort === "dueDate") return (left.dueDate ?? "9999").localeCompare(right.dueDate ?? "9999");
      if (sort === "priority") return priorityRank[left.priority] - priorityRank[right.priority];
      if (sort === "status") return left.status.localeCompare(right.status);
      return right.updatedAt.localeCompare(left.updatedAt);
    });
  }, [tasks, search, sort]);

  async function createTask(request: CreateTaskRequest, targetScope: string | null) {
    if (!organizationId || !scopeKey || !targetScope || targetScope !== scopeKey || currentScope.current !== targetScope) {
      throw new Error("The project changed. Reopen the form in the current project before creating a task.");
    }
    const createdTask = await tasksApi.create(organizationId, workspaceId, projectId, {
      ...request,
      position: nextTaskPosition(tasks),
    });
    if (currentScope.current === targetScope) {
      setTaskState((current) => ({ ...current, tasks: [...current.tasks, createdTask] }));
      setCreateDialogScope(null);
    }
  }

  async function reloadConflictedTask(taskId: string, targetScope: string, orgId: string, exposeChoice: boolean) {
    if (currentScope.current !== targetScope) return;
    if (exposeChoice) setConflictState({ taskId, latestTask: null, loading: true, error: null });
    try {
      const latestTask = await tasksApi.get(orgId, workspaceId, projectId, taskId);
      if (currentScope.current === targetScope) {
        setTaskState((current) => ({
          ...current,
          tasks: current.tasks.map((task) => task.id === taskId ? latestTask : task),
        }));
        if (exposeChoice && currentSelection.current === taskId) {
          setConflictState({ taskId, latestTask, loading: false, error: null });
        }
      }
    } catch (cause) {
      if (currentScope.current === targetScope && exposeChoice && currentSelection.current === taskId) {
        setConflictState({ taskId, latestTask: null, loading: false, error: getErrorMessage(cause) });
      }
    }
  }

  async function updateTask(taskId: string, request: UpdateTaskRequest, preserveDraftOnConflict = false) {
    if (!organizationId || !scopeKey) return;
    const targetScope = scopeKey;
    setActionError(null);
    setUpdatingIds((current) => new Set(current).add(taskId));
    try {
      const updatedTask = await tasksApi.update(organizationId, workspaceId, projectId, taskId, request);
      if (currentScope.current === targetScope) {
        setTaskState((current) => ({
          ...current,
          tasks: current.tasks.map((task) => task.id === taskId ? updatedTask : task),
        }));
      }
    } catch (cause) {
      if (currentScope.current === targetScope) {
        const isConflict = axios.isAxiosError(cause) && cause.response?.status === 409;
        const message = isConflict
          ? "This task changed elsewhere. Review the conflict before saving again."
          : getErrorMessage(cause);
        setActionError(message);
        if (isConflict) {
          await reloadConflictedTask(taskId, targetScope, organizationId, preserveDraftOnConflict);
        }
      }
      throw new Error(getErrorMessage(cause));
    } finally {
      if (currentScope.current === targetScope) {
        setUpdatingIds((current) => {
          const next = new Set(current);
          next.delete(taskId);
          return next;
        });
      }
    }
  }

  if (!activeOrganization) {
    return <PanelMessage>Select an organization from the header to open this project.</PanelMessage>;
  }
  if (overviewStatus === "loading" || overviewStatus === "idle") return <PanelMessage>Loading project…</PanelMessage>;
  if (overviewStatus === "error") return <PanelMessage error>{overviewError ?? "Project data could not be loaded."}</PanelMessage>;
  const workspace = workspaces.find((item) => item.id === workspaceId);
  if (!workspace || !project) {
    return <PanelMessage error>Project not found in the active organization.</PanelMessage>;
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div className="min-w-0">
          <Link to={`/app/workspaces/${workspaceId}`} className="mb-3 inline-flex items-center gap-2 text-xs text-slate-500 transition hover:text-violet-300"><ArrowLeft className="h-3.5 w-3.5" />{workspace.name}</Link>
          <p className="text-xs font-semibold uppercase tracking-[0.18em] text-violet-300">Project</p>
          <h1 className="mt-1 truncate text-2xl font-semibold tracking-tight text-white">{project?.name ?? "Project"}</h1>
          {project?.description && <p className="mt-2 max-w-2xl text-sm text-slate-400">{project.description}</p>}
        </div>
        {canManage && <button ref={createTrigger} onClick={(event) => {
          createTrigger.current = event.currentTarget;
          setCreateDialogScope(scopeKey);
        }} className="inline-flex items-center gap-2 rounded-lg bg-violet-500 px-4 py-2.5 text-sm font-semibold text-white shadow-lg shadow-violet-950/30 transition hover:bg-violet-400"><Plus className="h-4 w-4" />New task</button>}
      </div>

      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-800 pb-4">
        <label className="flex min-w-56 flex-1 items-center gap-2 rounded-lg border border-slate-800 bg-slate-900/70 px-3 py-2.5 text-slate-500 focus-within:border-violet-500/60 sm:max-w-md">
          <Search className="h-4 w-4" /><span className="sr-only">Search tasks</span>
          <input value={search} onChange={(event) => setSearch(event.target.value)} placeholder="Search tasks…" className="w-full bg-transparent text-sm text-slate-200 outline-none placeholder:text-slate-600" />
        </label>
        <div className="flex items-center rounded-lg border border-slate-800 bg-slate-900 p-1" role="group" aria-label="Task view">
          <button onClick={() => setView("board")} aria-pressed={view === "board"} className={`flex items-center gap-2 rounded-md px-3 py-1.5 text-xs font-medium ${view === "board" ? "bg-slate-700 text-white" : "text-slate-400 hover:text-white"}`}><LayoutGrid className="h-3.5 w-3.5" />Board</button>
          <button onClick={() => setView("list")} aria-pressed={view === "list"} className={`flex items-center gap-2 rounded-md px-3 py-1.5 text-xs font-medium ${view === "list" ? "bg-slate-700 text-white" : "text-slate-400 hover:text-white"}`}><List className="h-3.5 w-3.5" />List</button>
        </div>
      </div>

      {currentState.status === "loading" && <PanelMessage>Loading tasks…</PanelMessage>}
      {currentState.status === "error" && <PanelMessage error>{currentState.error ?? "Could not load tasks."}</PanelMessage>}
      {actionError && !selectedTask && <p role="alert" className="rounded-lg border border-rose-900/60 bg-rose-950/30 px-4 py-3 text-sm text-rose-200">{actionError}</p>}
      {currentState.status === "loaded" && tasks.length === 0 && <PanelMessage>This project has no tasks yet. Create one to get started.</PanelMessage>}
      {currentState.status === "loaded" && view === "board" && (
        <TaskBoard tasks={visibleTasks} updatingIds={updatingIds} onSelect={(task) => { setSelectedTaskId(task.id); setActionError(null); setConflictState(null); }} onStatusChange={(task, status) => { void updateTask(task.id, { expectedVersion: task.version, status }).catch(() => undefined); }} />
      )}
      {currentState.status === "loaded" && view === "list" && (
        <TaskList tasks={visibleTasks} onSelect={(task) => { setSelectedTaskId(task.id); setActionError(null); setConflictState(null); }} sort={sort} onSortChange={setSort} />
      )}
      {currentState.status === "loaded" && tasks.length > 0 && visibleTasks.length === 0 && view === "board" && <PanelMessage>No tasks match your search.</PanelMessage>}

      {createDialogScope !== null && createDialogScope === scopeKey && <CreateTaskModal
        canAssign={canManage}
        organizationId={activeOrganization.id}
        position={nextTaskPosition(tasks)}
        returnFocusTo={createTrigger.current}
        onClose={() => setCreateDialogScope(null)}
        onCreate={(request) => createTask(request, createDialogScope)}
      />}
      {selectedTask && <TaskDetailsPanel
        task={selectedTask}
        canAssign={canManage}
        organizationId={activeOrganization.id}
        saving={updatingIds.has(selectedTask.id)}
        error={conflictState?.taskId === selectedTask.id ? null : actionError}
        conflict={conflictState?.taskId === selectedTask.id ? conflictState : null}
        onClose={() => setSelectedTaskId(null)}
        onSave={(request) => updateTask(selectedTask.id, request, true)}
        onReloadServer={() => { setConflictState(null); setActionError(null); }}
        onReapplyDraft={() => { setConflictState(null); setActionError(null); }}
        onRetryConflict={() => {
          if (organizationId && scopeKey) void reloadConflictedTask(selectedTask.id, scopeKey, organizationId, true);
        }}
      />}
    </div>
  );
}

function PanelMessage({ children, error = false }: { children: string; error?: boolean }) {
  return <p role={error ? "alert" : "status"} className={`rounded-xl border px-5 py-8 text-center text-sm ${error ? "border-rose-900/50 bg-rose-950/20 text-rose-200" : "border-dashed border-slate-800 text-slate-500"}`}>{children}</p>;
}

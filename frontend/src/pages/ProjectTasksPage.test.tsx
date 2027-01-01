import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { AxiosError, type AxiosAdapter, type AxiosResponse, type InternalAxiosRequestConfig } from "axios";
import { MemoryRouter } from "react-router-dom";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import api from "../api/client";
import type { Task, UpdateTaskRequest } from "../api/tasks";
import { AuthProvider } from "../auth/AuthContext";
import { OrganizationProvider } from "../organization/OrganizationContext";
import { WorkspaceOverviewProvider } from "../workspace/WorkspaceOverviewContext";
import { ProjectTasksPage } from "./ProjectTasksPage";

const ORGANIZATION = "/api/v1/organizations/org-1";
const TASKS = `${ORGANIZATION}/workspaces/workspace-1/projects/project-1/tasks`;
const TIMESTAMP = "2026-01-01T00:00:00Z";

const initialTask: Task = {
  id: "task-1",
  version: 0,
  organizationId: "org-1",
  workspaceId: "workspace-1",
  projectId: "project-1",
  assigneeId: null,
  title: "Original title",
  description: "Original description",
  status: "TODO",
  priority: "MEDIUM",
  dueDate: null,
  position: 0,
  completedAt: null,
  createdAt: TIMESTAMP,
  updatedAt: TIMESTAMP,
};

// A stand-in for the backend at the HTTP boundary. Everything above Axios is real.
let serverTask: Task;
let updateRequests: UpdateTaskRequest[];
let latestTaskRequests: number;
let latestTaskGate: Promise<void> | null;
const originalAdapter = api.defaults.adapter;

function respond(config: InternalAxiosRequestConfig, data: unknown, status = 200): AxiosResponse {
  return { config, data, status, statusText: String(status), headers: {} };
}

const fakeServer: AxiosAdapter = async (config) => {
  const method = config.method?.toUpperCase();
  const route = `${method} ${config.url}`;

  if (route === "GET /api/v1/auth/me") return respond(config, { id: "user-1", email: "member@example.test" });
  if (route === "GET /api/v1/auth/csrf") return respond(config, { token: "test-token", headerName: "X-CSRF-TOKEN" });
  if (route === "GET /api/v1/organizations") {
    // MEMBER can edit tasks but not assign them, so no member list is requested.
    return respond(config, [{ id: "org-1", name: "Acme", slug: "acme", role: "MEMBER" }]);
  }
  if (route === `GET ${ORGANIZATION}/workspaces`) {
    return respond(config, [{ id: "workspace-1", organizationId: "org-1", name: "Engineering" }]);
  }
  if (route === `GET ${ORGANIZATION}/workspaces/workspace-1/projects`) {
    return respond(config, [{ id: "project-1", organizationId: "org-1", workspaceId: "workspace-1", name: "Apollo", description: null }]);
  }
  if (route === `GET ${TASKS}`) return respond(config, [serverTask]);
  if (route === `GET ${TASKS}/task-1`) {
    latestTaskRequests += 1;
    await latestTaskGate;
    return respond(config, serverTask);
  }
  if (route === `PATCH ${TASKS}/task-1`) {
    const request = JSON.parse(config.data as string) as UpdateTaskRequest;
    updateRequests.push(request);
    if (request.expectedVersion !== serverTask.version) {
      const response = respond(config, { status: 409, detail: "Task version conflict" }, 409);
      throw new AxiosError("Conflict", AxiosError.ERR_BAD_REQUEST, config, null, response);
    }
    const { expectedVersion, ...changes } = request;
    serverTask = { ...serverTask, ...changes, version: expectedVersion + 1 };
    return respond(config, serverTask);
  }
  throw new Error(`Unexpected request: ${route}`);
};

function editByAnotherUser() {
  // Jumping several versions shows the client takes the server's number rather than guessing it.
  serverTask = { ...serverTask, version: 3, title: "Server title", description: "Server description" };
}

async function openTask() {
  const user = userEvent.setup();
  render(
    <MemoryRouter>
      <AuthProvider>
        <OrganizationProvider>
          <WorkspaceOverviewProvider>
            <ProjectTasksPage workspaceId="workspace-1" projectId="project-1" />
          </WorkspaceOverviewProvider>
        </OrganizationProvider>
      </AuthProvider>
    </MemoryRouter>,
  );
  await user.click(await screen.findByRole("button", { name: "Open Original title details" }));
  const dialog = within(screen.getByRole("dialog"));
  return {
    user,
    dialog,
    title: dialog.getByRole("textbox", { name: "Title" }),
    description: dialog.getByRole("textbox", { name: "Description" }),
    saveButton: () => dialog.getByRole("button", { name: /^(Save changes|Saving…)$/ }),
  };
}

async function saveStaleDraft() {
  const view = await openTask();
  await view.user.clear(view.title);
  await view.user.type(view.title, "My unsaved title");
  editByAnotherUser();
  await view.user.click(view.saveButton());
  await view.dialog.findByText("This task changed while you were editing.");
  // Resolution choices stay disabled until the latest server version has loaded.
  await waitFor(() => expect(view.dialog.getByRole("button", { name: "Keep and reapply my draft" })).toBeEnabled());
  return view;
}

describe("task optimistic-locking conflicts", () => {
  beforeEach(() => {
    serverTask = { ...initialTask };
    updateRequests = [];
    latestTaskRequests = 0;
    latestTaskGate = null;
    api.defaults.adapter = fakeServer;
  });

  afterEach(() => {
    api.defaults.adapter = originalAdapter;
  });

  it("shows the conflict, keeps the draft, blocks saving and does not retry", async () => {
    let releaseLatestTask = () => {};
    latestTaskGate = new Promise<void>((resolve) => { releaseLatestTask = resolve; });
    const { user, dialog, title, description, saveButton } = await openTask();
    await user.clear(title);
    await user.type(title, "My unsaved title");
    editByAnotherUser();

    await user.click(saveButton());

    // While the latest version is still loading.
    expect(await dialog.findByText("This task changed while you were editing.")).toBeInTheDocument();
    expect(saveButton()).toBeDisabled();
    expect(dialog.getByRole("button", { name: "Reload server values" })).toBeDisabled();
    expect(dialog.getByRole("button", { name: "Keep and reapply my draft" })).toBeDisabled();

    releaseLatestTask();

    await waitFor(() => expect(dialog.getByRole("button", { name: "Reload server values" })).toBeEnabled());
    expect(saveButton()).toHaveTextContent("Save changes");
    expect(saveButton()).toBeDisabled();
    expect(title).toHaveValue("My unsaved title");
    expect(description).toHaveValue("Original description");
    expect(latestTaskRequests).toBe(1);
    expect(updateRequests).toHaveLength(1);
    expect(updateRequests[0]).toMatchObject({ expectedVersion: 0, title: "My unsaved title" });
  });

  it("replaces the draft on reload and then saves against the latest version", async () => {
    const { user, dialog, title, description, saveButton } = await saveStaleDraft();

    await user.click(dialog.getByRole("button", { name: "Reload server values" }));

    expect(title).toHaveValue("Server title");
    expect(description).toHaveValue("Server description");
    expect(dialog.queryByText("This task changed while you were editing.")).not.toBeInTheDocument();
    expect(updateRequests).toHaveLength(1);

    await user.click(saveButton());

    await waitFor(() => expect(serverTask.version).toBe(4));
    expect(updateRequests).toHaveLength(2);
    expect(updateRequests[1]).toMatchObject({ expectedVersion: 3, title: "Server title" });
  });

  it("keeps the draft and saves it against the latest version only when asked to", async () => {
    const { user, dialog, title, saveButton } = await saveStaleDraft();

    await user.click(dialog.getByRole("button", { name: "Keep and reapply my draft" }));

    expect(title).toHaveValue("My unsaved title");
    expect(saveButton()).toBeEnabled();
    expect(updateRequests).toHaveLength(1);

    await user.click(saveButton());

    await waitFor(() => expect(serverTask.version).toBe(4));
    expect(updateRequests).toHaveLength(2);
    // Only the edited field and version are asserted. What happens to untouched
    // fields on reapply is deliberately not locked in by this test.
    expect(updateRequests[1]).toMatchObject({ expectedVersion: 3, title: "My unsaved title" });
    expect(serverTask.title).toBe("My unsaved title");
  });

  it("uses the version returned by a successful save for the next save", async () => {
    const { user, dialog, title, saveButton } = await openTask();

    await user.clear(title);
    await user.type(title, "First edit");
    await user.click(saveButton());
    await waitFor(() => expect(saveButton()).toHaveTextContent("Save changes"));
    await user.clear(title);
    await user.type(title, "Second edit");
    await user.click(saveButton());

    await waitFor(() => expect(serverTask.version).toBe(2));
    expect(updateRequests.map((request) => request.expectedVersion)).toEqual([0, 1]);
    expect(dialog.queryByText("This task changed while you were editing.")).not.toBeInTheDocument();
  });
});

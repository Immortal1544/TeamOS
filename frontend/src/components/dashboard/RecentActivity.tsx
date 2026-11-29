import { useEffect, useState } from "react";
import { Activity as ActivityIcon } from "lucide-react";
import { activityApi, type ActivityEvent } from "../../api/activity";
import { getErrorMessage } from "../../api/client";
import { useOrganization } from "../../organization/OrganizationContext";

interface ActivityState {
  organizationId: string | null;
  items: ActivityEvent[];
  status: "idle" | "loading" | "loaded" | "error";
  error: string | null;
}

export function RecentActivity() {
  const { activeOrganization } = useOrganization();
  const organizationId = activeOrganization?.id ?? null;
  const [state, setState] = useState<ActivityState>({
    organizationId: null,
    items: [],
    status: "idle",
    error: null,
  });

  useEffect(() => {
    let active = true;
    if (!organizationId) {
      setState({ organizationId: null, items: [], status: "idle", error: null });
      return () => { active = false; };
    }

    setState({ organizationId, items: [], status: "loading", error: null });
    void activityApi.list(organizationId, 0, 20).then((page) => {
      if (active) setState({ organizationId, items: page.items, status: "loaded", error: null });
    }).catch((cause: unknown) => {
      if (active) setState({ organizationId, items: [], status: "error", error: getErrorMessage(cause) });
    });
    return () => { active = false; };
  }, [organizationId]);

  const currentState = state.organizationId === organizationId
    ? state
    : { organizationId, items: [], status: organizationId ? "loading" as const : "idle" as const, error: null };

  return (
    <section id="activity" aria-labelledby="recent-activity-title" className="rounded-xl border border-slate-800 bg-slate-900/70">
      <header className="flex items-center gap-3 border-b border-slate-800 px-5 py-4">
        <ActivityIcon className="h-4 w-4 text-cyan-400" />
        <div><h2 id="recent-activity-title" className="font-semibold text-white">Recent activity</h2><p className="text-xs text-slate-500">Latest 20 organization events</p></div>
      </header>
      {!organizationId && <p className="px-5 py-6 text-sm text-slate-400">Select an organization to view activity.</p>}
      {organizationId && currentState.status === "loading" && <p role="status" className="px-5 py-6 text-sm text-slate-400">Loading activity…</p>}
      {organizationId && currentState.status === "error" && <p role="alert" className="px-5 py-6 text-sm text-red-300">{currentState.error}</p>}
      {organizationId && currentState.status === "loaded" && currentState.items.length === 0 && <p className="px-5 py-6 text-sm text-slate-400">No activity has been recorded yet.</p>}
      {organizationId && currentState.status === "loaded" && currentState.items.length > 0 && (
        <ol className="divide-y divide-slate-800">
          {currentState.items.map((event) => (
            <li key={event.id} className="flex items-start justify-between gap-4 px-5 py-4">
              <div className="min-w-0">
                <p className="text-sm font-medium text-slate-200">{eventLabel(event.eventType)}</p>
                <p className="mt-1 truncate text-xs text-slate-500">{event.resourceType.toLowerCase()} · {event.resourceId}</p>
              </div>
              <time className="shrink-0 text-xs text-slate-500" dateTime={event.createdAt}>{formatDate(event.createdAt)}</time>
            </li>
          ))}
        </ol>
      )}
    </section>
  );
}

function eventLabel(eventType: ActivityEvent["eventType"]) {
  return eventType.toLowerCase().replaceAll("_", " ").replace(/\b\w/g, (letter) => letter.toUpperCase());
}

function formatDate(value: string) {
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? "" : new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" }).format(date);
}

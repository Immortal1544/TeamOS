import { ProjectOverview } from "../components/dashboard/ProjectOverview";
import { RecentActivity } from "../components/dashboard/RecentActivity";

export function DashboardPage() {
  return (
    <div className="space-y-8">
      <ProjectOverview />
      <RecentActivity />
    </div>
  );
}

export function ActivityPage() {
  return (
    <div className="space-y-5">
      <div><p className="text-sm font-medium text-cyan-400">Organization</p><h1 className="mt-1 text-2xl font-bold">Activity</h1></div>
      <RecentActivity />
    </div>
  );
}

export function WorkspacePage({ workspaceId }: { workspaceId: string }) {
  return <ProjectOverview workspaceId={workspaceId} />;
}

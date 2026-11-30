import { Outlet } from "react-router-dom";
import { Header } from "./Header";
import { Sidebar } from "./Sidebar";
import { WorkspaceOverviewProvider } from "../../workspace/WorkspaceOverviewContext";
import { NotificationRealtimeProvider } from "../../notifications/NotificationRealtimeProvider";

function ApplicationFrame() {
  return (
    <div className="min-h-screen bg-slate-950 text-slate-100 md:flex">
      <Sidebar />
      <div className="min-w-0 flex-1">
        <Header />
        <main className="mx-auto w-full max-w-7xl px-5 py-8 md:px-8">
          <Outlet />
        </main>
      </div>
    </div>
  );
}

export function ApplicationLayout() {
  return <WorkspaceOverviewProvider><NotificationRealtimeProvider><ApplicationFrame /></NotificationRealtimeProvider></WorkspaceOverviewProvider>;
}

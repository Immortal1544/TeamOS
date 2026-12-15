import { Activity, LayoutDashboard, UsersRound } from "lucide-react";
import { NavLink } from "react-router-dom";
import { useOrganization } from "../../organization/OrganizationContext";
import { WorkspaceNavigation } from "./WorkspaceNavigation";

const linkClass = ({ isActive }: { isActive: boolean }) =>
  `flex items-center gap-3 rounded-lg px-3 py-2 text-sm transition ${isActive ? "bg-slate-800 text-cyan-300" : "text-slate-400 hover:bg-slate-900 hover:text-white"}`;

export function Sidebar() {
  const { activeOrganization } = useOrganization();
  const canManageMembers = activeOrganization?.role === "OWNER" || activeOrganization?.role === "ADMIN";

  return (
    <aside className="flex w-full shrink-0 flex-col border-b border-slate-800 bg-slate-950 p-4 md:min-h-screen md:w-64 md:border-b-0 md:border-r">
      <NavLink to="/app" className="mb-8 flex items-center gap-3 px-3 py-2 text-lg font-bold text-white">
        <LayoutDashboard className="h-6 w-6 text-cyan-400" /> TeamOS
      </NavLink>
      <nav className="space-y-1" aria-label="Main navigation">
        <NavLink to="/app" end className={linkClass}><LayoutDashboard className="h-4 w-4" /> Overview</NavLink>
        <NavLink to="/app/activity" className={linkClass}><Activity className="h-4 w-4" /> Activity</NavLink>
        {canManageMembers && <NavLink to="/app/members" className={linkClass}><UsersRound className="h-4 w-4" /> Members</NavLink>}
      </nav>
      <WorkspaceNavigation />
    </aside>
  );
}

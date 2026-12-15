import { useEffect, useRef, useState, type KeyboardEvent as ReactKeyboardEvent } from "react";
import { UserRound } from "lucide-react";
import { useAuth } from "../../auth/AuthContext";
import { useOrganization } from "../../organization/OrganizationContext";
import { NotificationCenter } from "../notifications/NotificationCenter";
import { Link } from "react-router-dom";

export function Header() {
  const { logout, error: authError } = useAuth();
  const { organizations, activeOrganization, status, error, selectOrganization } = useOrganization();
  const [signOutError, setSignOutError] = useState<string | null>(null);
  const [profileMenuOpen, setProfileMenuOpen] = useState(false);
  const profileMenuRef = useRef<HTMLDivElement>(null);
  const profileButtonRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (!profileMenuOpen) return;

    function closeOnOutsideClick(event: PointerEvent) {
      if (event.target instanceof Node && !profileMenuRef.current?.contains(event.target)) {
        setProfileMenuOpen(false);
      }
    }

    function closeOnEscape(event: KeyboardEvent) {
      if (event.key === "Escape") {
        setProfileMenuOpen(false);
        profileButtonRef.current?.focus();
      }
    }

    document.addEventListener("pointerdown", closeOnOutsideClick);
    document.addEventListener("keydown", closeOnEscape);
    return () => {
      document.removeEventListener("pointerdown", closeOnOutsideClick);
      document.removeEventListener("keydown", closeOnEscape);
    };
  }, [profileMenuOpen]);

  async function signOut() {
    setProfileMenuOpen(false);
    setSignOutError(null);
    try {
      await logout();
    } catch {
      setSignOutError("Sign out failed. You are still signed in. Please try again.");
    }
  }

  function closeProfileMenu() {
    setProfileMenuOpen(false);
    profileButtonRef.current?.focus();
  }

  function handleMenuKeyDown(event: ReactKeyboardEvent<HTMLDivElement>) {
    if (event.key !== "ArrowDown" && event.key !== "ArrowUp") return;
    const items = Array.from(event.currentTarget.querySelectorAll<HTMLElement>("[role='menuitem']"));
    if (items.length === 0) return;
    event.preventDefault();
    const currentIndex = items.findIndex((item) => item === document.activeElement);
    const nextIndex = event.key === "ArrowDown"
      ? (currentIndex + 1) % items.length
      : (currentIndex <= 0 ? items.length - 1 : currentIndex - 1);
    items[nextIndex].focus();
  }

  return (
    <header className="flex flex-wrap items-center justify-between gap-4 border-b border-slate-800 bg-slate-950/80 px-5 py-4 md:px-8">
      <div className="flex min-w-0 flex-1 items-center gap-4">
        <label className="sr-only" htmlFor="active-organization">Active organization</label>
        <select
          id="active-organization"
          aria-label="Active organization"
          disabled={status !== "loaded" || organizations.length === 0}
          value={activeOrganization?.id ?? ""}
          onChange={(event) => selectOrganization(event.target.value)}
          className="max-w-xs rounded-lg border border-slate-700 bg-slate-900 px-3 py-2 text-sm text-white disabled:opacity-60"
        >
          <option value="">{status === "loading" ? "Loading organizations…" : "Select organization"}</option>
          {organizations.map((organization) => (
            <option key={organization.id} value={organization.id}>{organization.name} · {organization.role}</option>
          ))}
        </select>
        {status === "error" && <span role="alert" className="text-sm text-red-300">{error}</span>}
      </div>
      <div className="flex items-center gap-4">
        <NotificationCenter organizationId={activeOrganization?.id ?? null} />
        <div ref={profileMenuRef} className="relative">
          <button
            ref={profileButtonRef}
            type="button"
            aria-label={profileMenuOpen ? "Close account menu" : "Open account menu"}
            aria-haspopup="menu"
            aria-expanded={profileMenuOpen}
            aria-controls="account-menu"
            onClick={() => setProfileMenuOpen((open) => !open)}
            className="flex h-10 w-10 items-center justify-center rounded-full border border-slate-700 bg-slate-900 text-slate-200 transition hover:border-violet-500 hover:bg-slate-800 focus:outline-none focus:ring-2 focus:ring-violet-500 focus:ring-offset-2 focus:ring-offset-slate-950"
          >
            <UserRound className="h-5 w-5" aria-hidden="true" />
          </button>
          {profileMenuOpen && (
            <div id="account-menu" role="menu" aria-label="Account actions" onKeyDown={handleMenuKeyDown} className="absolute right-0 z-40 mt-2 w-48 rounded-xl border border-slate-700 bg-slate-900 p-2 shadow-xl shadow-black/40">
              <Link role="menuitem" to="/app/settings" onClick={closeProfileMenu} className="block rounded-lg px-3 py-2 text-sm text-slate-200 hover:bg-slate-800 focus:outline-none focus:ring-2 focus:ring-violet-500">Account Settings</Link>
              <button role="menuitem" type="button" onClick={signOut} className="mt-1 w-full rounded-lg px-3 py-2 text-left text-sm text-slate-300 hover:bg-slate-800 focus:outline-none focus:ring-2 focus:ring-violet-500">Sign out</button>
            </div>
          )}
        </div>
      </div>
      {(signOutError || authError) && <p role="alert" className="basis-full text-sm text-amber-300">{signOutError ?? authError}</p>}
    </header>
  );
}

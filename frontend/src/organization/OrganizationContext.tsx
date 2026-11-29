import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { organizationsApi, type OrganizationSummary } from "../api/organizations";
import { getErrorMessage } from "../api/client";
import { useAuth } from "../auth/AuthContext";

interface OrganizationContextValue {
  organizations: OrganizationSummary[];
  activeOrganization: OrganizationSummary | null;
  status: "idle" | "loading" | "loaded" | "error";
  error: string | null;
  selectOrganization(id: string): void;
}

const OrganizationContext = createContext<OrganizationContextValue | null>(null);

export function OrganizationProvider({ children }: { children: ReactNode }) {
  const { user, status: authStatus } = useAuth();
  const [state, setState] = useState<{
    userId: string | null;
    organizations: OrganizationSummary[];
    activeOrganization: OrganizationSummary | null;
    status: OrganizationContextValue["status"];
    error: string | null;
  }>({
    userId: null,
    organizations: [],
    activeOrganization: null,
    status: "idle",
    error: null,
  });

  useEffect(() => {
    let active = true;
    if (!user) {
      setState({
        userId: null,
        organizations: [],
        activeOrganization: null,
        status: "idle",
        error: null,
      });
      return () => { active = false; };
    }

    // During logout the user identity remains available while auth status is
    // temporarily loading. Preserve this user's in-memory selection then.
    if (authStatus !== "authenticated") return () => { active = false; };

    setState((current) => current.userId === user.id
      ? { ...current, status: "loading", error: null }
      : {
          userId: user.id,
          organizations: [],
          activeOrganization: null,
          status: "loading",
          error: null,
        });
    void organizationsApi.list().then((items) => {
      if (active) {
        setState((current) => current.userId === user.id
          ? { ...current, organizations: items, status: "loaded" }
          : current);
      }
    }).catch((cause: unknown) => {
      if (active) {
        setState((current) => current.userId === user.id
          ? { ...current, status: "error", error: getErrorMessage(cause) }
          : current);
      }
    });
    return () => { active = false; };
  }, [user?.id, authStatus]);

  // Effects run after render. Gate the exposed state synchronously so an
  // identity change or logout cannot render another user's organization data.
  const ownsState = authStatus === "authenticated" && !!user && state.userId === user.id;
  const organizations = ownsState ? state.organizations : [];
  const activeOrganization = ownsState ? state.activeOrganization : null;
  const status = ownsState ? state.status : authStatus === "authenticated" ? "loading" : "idle";
  const error = ownsState ? state.error : null;

  const selectOrganization = useCallback((id: string) => {
    setState((current) => {
      if (!user || current.userId !== user.id) return current;
      return {
        ...current,
        activeOrganization: current.organizations.find((organization) => organization.id === id) ?? null,
      };
    });
  }, [user?.id]);

  const value = useMemo(() => ({
    organizations, activeOrganization, status, error, selectOrganization,
  }), [organizations, activeOrganization, status, error, selectOrganization]);

  return <OrganizationContext.Provider value={value}>{children}</OrganizationContext.Provider>;
}

export function useOrganization() {
  const context = useContext(OrganizationContext);
  if (!context) throw new Error("useOrganization must be used within OrganizationProvider");
  return context;
}

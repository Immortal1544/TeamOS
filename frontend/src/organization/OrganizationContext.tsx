import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { organizationsApi, type OrganizationSummary } from "../api/organizations";
import { getErrorMessage, setOrganizationAccessDeniedHandler } from "../api/client";
import { useAuth } from "../auth/AuthContext";

interface OrganizationContextValue {
  organizations: OrganizationSummary[];
  activeOrganization: OrganizationSummary | null;
  status: "idle" | "loading" | "loaded" | "error";
  error: string | null;
  refreshOrganizations(): Promise<boolean>;
  selectOrganization(id: string): void;
}

const OrganizationContext = createContext<OrganizationContextValue | null>(null);
const ORGANIZATION_STORAGE_PREFIX = "teamos.activeOrganization.";

function organizationStorageKey(userId: string) {
  return `${ORGANIZATION_STORAGE_PREFIX}${userId}`;
}

function readOrganizationId(userId: string): string | null {
  try {
    return window.localStorage.getItem(organizationStorageKey(userId));
  } catch {
    return null;
  }
}

function writeOrganizationId(userId: string, organizationId: string | null) {
  try {
    const key = organizationStorageKey(userId);
    if (organizationId) window.localStorage.setItem(key, organizationId);
    else window.localStorage.removeItem(key);
  } catch {
    // Organization selection still works in memory when browser storage is unavailable.
  }
}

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
  const stateRef = useRef(state);
  stateRef.current = state;
  const lastAuthenticatedUserId = useRef<string | null>(null);
  const organizationRequestGeneration = useRef(0);
  const organizationRefreshes = useRef(new Map<string, Promise<boolean>>());
  const authIdentityRef = useRef({ userId: user?.id ?? null, authStatus });
  authIdentityRef.current = { userId: user?.id ?? null, authStatus };

  const refreshOrganizationData = useCallback(async (
    failedOrganizationId?: string,
    forceRefresh = false,
  ): Promise<boolean> => {
    if (!user || authStatus !== "authenticated") return false;

    const beforeRefresh = stateRef.current;
    if (failedOrganizationId && (beforeRefresh.userId !== user.id
        || beforeRefresh.activeOrganization?.id !== failedOrganizationId)) return false;

    const refreshKey = `${user.id}:${failedOrganizationId ?? (forceRefresh ? "refresh" : "initial")}`;
    const inFlight = organizationRefreshes.current.get(refreshKey);
    if (inFlight) return inFlight;

    const previousOrganizationId = beforeRefresh.userId === user.id
      ? beforeRefresh.activeOrganization?.id ?? null
      : null;
    const savedId = readOrganizationId(user.id);
    const generation = ++organizationRequestGeneration.current;
    if (!failedOrganizationId) {
      setState((current) => current.userId === user.id
        ? { ...current, status: "loading", error: null }
        : {
            userId: user.id,
            organizations: [],
            activeOrganization: null,
            status: "loading",
            error: null,
          });
    }

    let refresh: Promise<boolean>;
    refresh = Promise.resolve().then(async () => {
      try {
        const items = await organizationsApi.list();
        const currentIdentity = authIdentityRef.current;
        if (generation !== organizationRequestGeneration.current
            || currentIdentity.userId !== user.id
            || currentIdentity.authStatus !== "authenticated") return false;

        const latestState = stateRef.current;
        const currentId = latestState.userId === user.id
          ? latestState.activeOrganization?.id ?? null
          : previousOrganizationId;
        const currentOrganization = currentId
          ? items.find((item) => item.id === currentId) ?? null
          : null;
        const savedOrganization = savedId
          ? items.find((item) => item.id === savedId) ?? null
          : null;

        let selectedOrganization: OrganizationSummary | null;
        if (currentOrganization) {
          // Keep a still-accessible selection, including one chosen while the request was pending.
          selectedOrganization = currentOrganization;
        } else if (failedOrganizationId) {
          // The failed scope is no longer accessible. Move to an accessible organization if one exists.
          selectedOrganization = savedId !== failedOrganizationId && savedOrganization
            ? savedOrganization
            : items[0] ?? null;
        } else {
          selectedOrganization = (previousOrganizationId && items.find((item) => item.id === previousOrganizationId))
            || savedOrganization
            || ((previousOrganizationId || currentId || savedId || items.length === 1)
              ? items[0] ?? null
              : null);
        }

        if (selectedOrganization) writeOrganizationId(user.id, selectedOrganization.id);
        else writeOrganizationId(user.id, null);

        setState((current) => current.userId === user.id
          ? { ...current, organizations: items, activeOrganization: selectedOrganization, status: "loaded", error: null }
          : current);
        return true;
      } catch (cause: unknown) {
        const currentIdentity = authIdentityRef.current;
        // A failed access check must leave the current selection and scoped state intact.
        // Initial/bootstrap failures still surface through the existing error state.
        if (!failedOrganizationId
            && generation === organizationRequestGeneration.current
            && currentIdentity.userId === user.id
            && currentIdentity.authStatus === "authenticated") {
          setState((current) => current.userId === user.id
            ? { ...current, status: "error", error: getErrorMessage(cause) }
            : current);
        }
        return false;
      } finally {
        if (organizationRefreshes.current.get(refreshKey) === refresh) {
          organizationRefreshes.current.delete(refreshKey);
        }
      }
    });
    organizationRefreshes.current.set(refreshKey, refresh);
    return refresh;
  }, [authStatus, user?.id]);

  const refreshOrganizations = useCallback(
    () => refreshOrganizationData(undefined, true),
    [refreshOrganizationData],
  );

  useEffect(() => {
    if (!user) {
      organizationRequestGeneration.current += 1;
      organizationRefreshes.current.clear();
      const previousUserId = lastAuthenticatedUserId.current ?? stateRef.current.userId;
      if (previousUserId) writeOrganizationId(previousUserId, null);
      lastAuthenticatedUserId.current = null;
      setState({
        userId: null,
        organizations: [],
        activeOrganization: null,
        status: "idle",
        error: null,
      });
      return;
    }

    // During logout the user identity remains available while auth status is
    // temporarily loading. Preserve this user's in-memory selection then.
    if (authStatus !== "authenticated") {
      organizationRequestGeneration.current += 1;
      organizationRefreshes.current.clear();
      return;
    }
    lastAuthenticatedUserId.current = user.id;
    void refreshOrganizationData();
    return () => {
      organizationRequestGeneration.current += 1;
      organizationRefreshes.current.clear();
    };
  }, [user?.id, authStatus, refreshOrganizationData]);

  useEffect(() => {
    setOrganizationAccessDeniedHandler((organizationId) => {
      void refreshOrganizationData(organizationId);
    });
    return () => {
      setOrganizationAccessDeniedHandler(undefined);
      organizationRequestGeneration.current += 1;
      organizationRefreshes.current.clear();
    };
  }, [refreshOrganizationData]);

  // Effects run after render. Gate the exposed state synchronously so an
  // identity change or logout cannot render another user's organization data.
  const ownsState = authStatus === "authenticated" && !!user && state.userId === user.id;
  const organizations = ownsState ? state.organizations : [];
  const activeOrganization = ownsState ? state.activeOrganization : null;
  const status = ownsState ? state.status : authStatus === "authenticated" ? "loading" : "idle";
  const error = ownsState ? state.error : null;

  const selectOrganization = useCallback((id: string) => {
    setState((current) => {
      if (authStatus !== "authenticated" || !user || current.userId !== user.id) return current;
      const selectedOrganization = current.organizations.find((organization) => organization.id === id);
      if (!selectedOrganization) return current;
      writeOrganizationId(user.id, selectedOrganization.id);
      return {
        ...current,
        activeOrganization: selectedOrganization,
      };
    });
  }, [authStatus, user?.id]);

  const value = useMemo(() => ({
    organizations, activeOrganization, status, error, refreshOrganizations, selectOrganization,
  }), [organizations, activeOrganization, status, error, refreshOrganizations, selectOrganization]);

  return <OrganizationContext.Provider value={value}>{children}</OrganizationContext.Provider>;
}

export function useOrganization() {
  const context = useContext(OrganizationContext);
  if (!context) throw new Error("useOrganization must be used within OrganizationProvider");
  return context;
}

import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import { Navigate } from "react-router-dom";
import { ArrowDown, ArrowUp, MailPlus, RefreshCw, UserMinus, UserPlus, UsersRound } from "lucide-react";
import { organizationMembersApi, type OrganizationMember } from "../api/organizationMembers";
import { organizationInvitationsApi, type OrganizationInvitationResponse } from "../api/organizationInvitations";
import { getErrorMessage } from "../api/client";
import { AddOrganizationMemberModal } from "../components/organization/AddOrganizationMemberModal";
import { CreateOrganizationInvitationModal } from "../components/organization/CreateOrganizationInvitationModal";
import { useOrganization } from "../organization/OrganizationContext";
import { useAuth } from "../auth/AuthContext";

type MembersState = {
  scope: string;
  members: OrganizationMember[];
  status: "loading" | "loaded" | "error";
  error: string | null;
};

type InvitationsState = {
  scope: string;
  invitations: OrganizationInvitationResponse[];
  status: "loading" | "loaded" | "error";
  error: string | null;
};

type DialogScope = {
  organizationId: string;
  identity: string;
  generation: number;
};

type RoleChangeFeedback = { scope: string; message: string; kind: "success" | "error" };
type RoleChangePending = { scope: string; membershipId: string };
type InvitationFeedback = { scope: string; message: string; kind: "success" | "error" | "info" };
type InvitationActionPending = {
  scope: string;
  invitationId: string;
  action: "cancel" | "resend";
};

function safeMembersError(cause: unknown) {
  const status = (cause as { response?: { status?: number } } | null)?.response?.status;
  if (status === 401) return "Your session has expired. Sign in again.";
  if (status === 403) return "You do not have permission to view members of this organization.";
  return getErrorMessage(cause);
}

function formatJoinedAt(value: string) {
  const date = new Date(value);
  return Number.isNaN(date.getTime())
    ? ""
    : new Intl.DateTimeFormat(undefined, { dateStyle: "medium" }).format(date);
}

function formatInvitationExpiry(value: string) {
  const date = new Date(value);
  return Number.isNaN(date.getTime())
    ? value
    : new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" }).format(date);
}

export function OrganizationMembersPage() {
  const { user } = useAuth();
  const { activeOrganization, status: organizationStatus, error: organizationError } = useOrganization();
  const organizationId = activeOrganization?.id ?? null;
  const currentOrganization = activeOrganization;
  const role = activeOrganization?.role ?? null;
  const canManageMembers = role === "OWNER" || role === "ADMIN";
  const scopeIdentity = `${organizationId ?? "none"}:${role ?? "none"}`;
  const scopeRef = useRef({ identity: scopeIdentity, generation: 0 });
  const requestGeneration = useRef(0);
  const invitationRequestGeneration = useRef(0);
  const mountedRef = useRef(false);
  const roleChangePendingRef = useRef<RoleChangePending | null>(null);
  const removePendingRef = useRef<RoleChangePending | null>(null);
  const invitationActionPendingRef = useRef<InvitationActionPending | null>(null);
  const returnFocusToRef = useRef<HTMLElement | null>(null);
  const [membersState, setMembersState] = useState<MembersState>({
    scope: "",
    members: [],
    status: "loading",
    error: null,
  });
  const [invitationsState, setInvitationsState] = useState<InvitationsState>({
    scope: "",
    invitations: [],
    status: "loading",
    error: null,
  });
  const [dialogScope, setDialogScope] = useState<DialogScope | null>(null);
  const [invitationDialogScope, setInvitationDialogScope] = useState<DialogScope | null>(null);
  const [refreshVersion, setRefreshVersion] = useState(0);
  const [roleChangePending, setRoleChangePending] = useState<RoleChangePending | null>(null);
  const [roleChangeFeedback, setRoleChangeFeedback] = useState<RoleChangeFeedback | null>(null);
  const [invitationActionPending, setInvitationActionPending] = useState<InvitationActionPending | null>(null);
  const [invitationFeedback, setInvitationFeedback] = useState<InvitationFeedback | null>(null);

  useLayoutEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      requestGeneration.current += 1;
      invitationRequestGeneration.current += 1;
    };
  }, []);

  useLayoutEffect(() => {
    if (scopeRef.current.identity !== scopeIdentity) {
      scopeRef.current = {
        identity: scopeIdentity,
        generation: scopeRef.current.generation + 1,
      };
      requestGeneration.current += 1;
      invitationRequestGeneration.current += 1;
      setDialogScope(null);
      setInvitationDialogScope(null);
      roleChangePendingRef.current = null;
      removePendingRef.current = null;
      invitationActionPendingRef.current = null;
      setRoleChangePending(null);
      setInvitationActionPending(null);
      setInvitationFeedback(null);
    }
  }, [scopeIdentity]);

  const scopeIsCurrent = useCallback((scope: DialogScope) =>
    scopeRef.current.identity === scope.identity
    && scopeRef.current.generation === scope.generation,
  []);

  const loadMembers = useCallback(async (scope: DialogScope): Promise<OrganizationMember[] | null> => {
    if (!mountedRef.current || !scopeIsCurrent(scope)) return null;
    const generation = ++requestGeneration.current;
    setMembersState({ scope: scope.identity, members: [], status: "loading", error: null });
    try {
      const members = await organizationMembersApi.list(scope.organizationId);
      if (mountedRef.current
        && scopeIsCurrent(scope)
        && requestGeneration.current === generation) {
        setMembersState({ scope: scope.identity, members, status: "loaded", error: null });
        return members;
      }
      return null;
    } catch (cause) {
      if (mountedRef.current
        && scopeIsCurrent(scope)
        && requestGeneration.current === generation) {
        setMembersState({ scope: scope.identity, members: [], status: "error", error: safeMembersError(cause) });
      }
      return null;
    }
  }, [scopeIsCurrent]);

  const loadInvitations = useCallback(async (
    scope: DialogScope,
  ): Promise<OrganizationInvitationResponse[] | null> => {
    if (!mountedRef.current || !scopeIsCurrent(scope)) return null;
    const generation = ++invitationRequestGeneration.current;
    setInvitationsState({
      scope: scope.identity,
      invitations: [],
      status: "loading",
      error: null,
    });
    try {
      const invitations = await organizationInvitationsApi.list(scope.organizationId);
      if (mountedRef.current
        && scopeIsCurrent(scope)
        && invitationRequestGeneration.current === generation) {
        setInvitationsState({
          scope: scope.identity,
          invitations,
          status: "loaded",
          error: null,
        });
        return invitations;
      }
      return null;
    } catch (cause) {
      if (mountedRef.current
        && scopeIsCurrent(scope)
        && invitationRequestGeneration.current === generation) {
        const status = (cause as { response?: { status?: number } } | null)?.response?.status;
        const error = status === 401
          ? "Your session has expired. Sign in again."
          : status === 403
            ? "You do not have permission to view invitations for this organization."
            : getErrorMessage(cause);
        setInvitationsState({
          scope: scope.identity,
          invitations: [],
          status: "error",
          error,
        });
      }
      return null;
    }
  }, [scopeIsCurrent]);

  useEffect(() => {
    const scope = organizationId && canManageMembers
      ? {
          organizationId,
          identity: scopeIdentity,
          generation: scopeRef.current.generation,
        }
      : null;

    if (scope) {
      void loadMembers(scope);
      void loadInvitations(scope);
    } else {
      requestGeneration.current += 1;
      invitationRequestGeneration.current += 1;
      setMembersState({ scope: scopeIdentity, members: [], status: "loading", error: null });
      setInvitationsState({ scope: scopeIdentity, invitations: [], status: "loading", error: null });
    }

    return () => {
      requestGeneration.current += 1;
      invitationRequestGeneration.current += 1;
    };
  }, [organizationId, canManageMembers, scopeIdentity, refreshVersion, loadMembers, loadInvitations]);

  const visibleState = membersState.scope === scopeIdentity
    ? membersState
    : { scope: scopeIdentity, members: [], status: "loading" as const, error: null };
  const visibleInvitationsState = invitationsState.scope === scopeIdentity
    ? invitationsState
    : { scope: scopeIdentity, invitations: [], status: "loading" as const, error: null };
  const pendingInvitations = visibleInvitationsState.invitations.filter(
    (invitation) => invitation.status === "PENDING",
  );
  const dialogIsOpen = !!dialogScope
    && !!organizationId
    && canManageMembers
    && dialogScope.organizationId === organizationId
    && dialogScope.identity === scopeIdentity
    && dialogScope.generation === scopeRef.current.generation;
  const invitationDialogIsOpen = !!invitationDialogScope
    && !!organizationId
    && canManageMembers
    && invitationDialogScope.organizationId === organizationId
    && invitationDialogScope.identity === scopeIdentity
    && invitationDialogScope.generation === scopeRef.current.generation;

  const openDialog = (trigger: HTMLButtonElement) => {
    if (!organizationId || !canManageMembers) return;
    returnFocusToRef.current = trigger;
    setDialogScope({
      organizationId,
      identity: scopeIdentity,
      generation: scopeRef.current.generation,
    });
  };

  const closeDialog = () => setDialogScope(null);
  const openInvitationDialog = (trigger: HTMLButtonElement) => {
    if (!organizationId || !canManageMembers) return;
    returnFocusToRef.current = trigger;
    setInvitationDialogScope({
      organizationId,
      identity: scopeIdentity,
      generation: scopeRef.current.generation,
    });
  };
  const closeInvitationDialog = () => setInvitationDialogScope(null);

  const addMember = useCallback(async (targetOrganizationId: string, email: string) => {
    const openedScope = dialogScope;
    if (!openedScope
      || openedScope.organizationId !== targetOrganizationId
      || !scopeIsCurrent(openedScope)) {
      throw new Error("The active organization changed. Reopen the member form and try again.");
    }

    await organizationMembersApi.add(targetOrganizationId, { email });
    if (mountedRef.current && scopeIsCurrent(openedScope)) {
      setRefreshVersion((version) => version + 1);
    }
  }, [dialogScope, scopeIsCurrent]);

  const createInvitation = useCallback(async (targetOrganizationId: string, email: string) => {
    const openedScope = invitationDialogScope;
    if (!openedScope
      || openedScope.organizationId !== targetOrganizationId
      || !scopeIsCurrent(openedScope)) {
      throw new Error("The active organization changed. Reopen the invitation form and try again.");
    }

    const invitation: OrganizationInvitationResponse =
      await organizationInvitationsApi.create(targetOrganizationId, { email });
    if (!scopeIsCurrent(openedScope)) {
      throw new Error("The active organization changed. Reopen the invitation form and try again.");
    }
    setInvitationFeedback(null);
    await loadInvitations(openedScope);
    return invitation;
  }, [invitationDialogScope, scopeIsCurrent, loadInvitations]);

  const cancelInvitation = useCallback(async (invitation: OrganizationInvitationResponse) => {
    if (!organizationId
      || invitation.status !== "PENDING"
      || invitationActionPendingRef.current?.scope === scopeIdentity) return;

    const openedScope: DialogScope = {
      organizationId,
      identity: scopeIdentity,
      generation: scopeRef.current.generation,
    };
    if (!scopeIsCurrent(openedScope)
      || !window.confirm(`Cancel the invitation to ${invitation.email}?`)) return;

    const pending = { scope: openedScope.identity, invitationId: invitation.invitationId, action: "cancel" as const };
    invitationActionPendingRef.current = pending;
    setInvitationActionPending(pending);
    setInvitationFeedback(null);
    try {
      await organizationInvitationsApi.cancel(organizationId, invitation.invitationId);
      if (!mountedRef.current || !scopeIsCurrent(openedScope)) return;

      const refreshed = await loadInvitations(openedScope);
      if (mountedRef.current && scopeIsCurrent(openedScope)) {
        setInvitationFeedback(refreshed
          ? { scope: openedScope.identity, kind: "success", message: "Invitation cancelled." }
          : {
              scope: openedScope.identity,
              kind: "error",
              message: "Invitation was cancelled, but the list could not be refreshed.",
            });
      }
    } catch (cause) {
      if (!mountedRef.current || !scopeIsCurrent(openedScope)) return;
      const status = (cause as { response?: { status?: number } } | null)?.response?.status;
      if (status === 409) {
        const refreshed = await loadInvitations(openedScope);
        if (mountedRef.current && scopeIsCurrent(openedScope)) {
          setInvitationFeedback(refreshed
            ? {
                scope: openedScope.identity,
                kind: "info",
                message: "The invitation changed before it could be cancelled. The list has been refreshed.",
              }
            : {
                scope: openedScope.identity,
                kind: "error",
                message: "The invitation could not be cancelled, and the list refresh failed.",
              });
        }
      } else {
        setInvitationFeedback({
          scope: openedScope.identity,
          kind: "error",
          message: getErrorMessage(cause),
        });
      }
    } finally {
      if (invitationActionPendingRef.current === pending) invitationActionPendingRef.current = null;
      if (mountedRef.current && scopeIsCurrent(openedScope)) setInvitationActionPending(null);
    }
  }, [organizationId, scopeIdentity, scopeIsCurrent, loadInvitations]);

  const resendInvitation = useCallback(async (invitation: OrganizationInvitationResponse) => {
    if (!organizationId
      || invitation.status !== "PENDING"
      || invitation.deliveryStatus !== "FAILED"
      || invitationActionPendingRef.current?.scope === scopeIdentity) return;

    const openedScope: DialogScope = {
      organizationId,
      identity: scopeIdentity,
      generation: scopeRef.current.generation,
    };
    if (!scopeIsCurrent(openedScope)) return;

    const pending = { scope: openedScope.identity, invitationId: invitation.invitationId, action: "resend" as const };
    invitationActionPendingRef.current = pending;
    setInvitationActionPending(pending);
    setInvitationFeedback(null);
    try {
      await organizationInvitationsApi.resend(organizationId, invitation.invitationId);
      if (!mountedRef.current || !scopeIsCurrent(openedScope)) return;

      const refreshed = await loadInvitations(openedScope);
      if (mountedRef.current && scopeIsCurrent(openedScope)) {
        setInvitationFeedback(refreshed
          ? { scope: openedScope.identity, kind: "success", message: `A resend was queued for ${invitation.email}.` }
          : {
              scope: openedScope.identity,
              kind: "error",
              message: "The resend was queued, but the invitation list could not be refreshed.",
            });
      }
    } catch (cause) {
      if (!mountedRef.current || !scopeIsCurrent(openedScope)) return;
      const status = (cause as { response?: { status?: number } } | null)?.response?.status;
      const error = cause as { isAxiosError?: boolean; response?: unknown } | null;
      const isNetworkError = error?.isAxiosError === true && !error.response;
      if (status === 409 || status === 404 || isNetworkError) {
        const refreshed = await loadInvitations(openedScope);
        if (mountedRef.current && scopeIsCurrent(openedScope)) {
          const message = status === 409
            ? refreshed
              ? "The invitation is no longer eligible for resend. The list has been refreshed."
              : "The invitation could not be resent, and the list refresh failed."
            : status === 404
              ? refreshed
                ? "The invitation could not be found. The list has been refreshed."
                : "The invitation could not be found, and the list refresh failed."
              : refreshed
                ? "The resend request could not be confirmed. Check the refreshed delivery status before trying again."
                : "The resend request could not be confirmed, and the invitation list could not be refreshed. Check your connection before retrying.";
          setInvitationFeedback({
            scope: openedScope.identity,
            kind: refreshed ? "info" : "error",
            message,
          });
        }
      } else if (status === 403) {
        setInvitationFeedback({
          scope: openedScope.identity,
          kind: "error",
          message: "You no longer have permission to manage invitations in this organization.",
        });
      } else {
        setInvitationFeedback({
          scope: openedScope.identity,
          kind: "error",
          message: getErrorMessage(cause),
        });
      }
    } finally {
      if (invitationActionPendingRef.current === pending) invitationActionPendingRef.current = null;
      if (mountedRef.current && scopeIsCurrent(openedScope)) setInvitationActionPending(null);
    }
  }, [organizationId, scopeIdentity, scopeIsCurrent, loadInvitations]);

  const changeMemberRole = useCallback(async (
    member: OrganizationMember,
    nextRole: "ADMIN" | "MEMBER",
  ) => {
    if (role !== "OWNER" || !organizationId || member.status !== "ACTIVE" || member.role === "OWNER") return;
    const validTransition = (member.role === "MEMBER" && nextRole === "ADMIN")
      || (member.role === "ADMIN" && nextRole === "MEMBER");
    if (!validTransition || roleChangePendingRef.current?.scope === scopeIdentity
        || removePendingRef.current?.scope === scopeIdentity) return;

    const openedScope: DialogScope = {
      organizationId,
      identity: scopeIdentity,
      generation: scopeRef.current.generation,
    };
    const action = nextRole === "ADMIN" ? "promote" : "demote";
    if (!window.confirm(`Are you sure you want to ${action} ${member.email} ${nextRole === "ADMIN" ? "to Admin" : "to Member"}?`)) return;

    const pending = { scope: openedScope.identity, membershipId: member.membershipId };
    roleChangePendingRef.current = pending;
    setRoleChangePending(pending);
    setRoleChangeFeedback(null);
    try {
      await organizationMembersApi.changeRole(openedScope.organizationId, member.membershipId, { role: nextRole });
      if (mountedRef.current && scopeIsCurrent(openedScope)) {
        setRoleChangeFeedback({
          scope: openedScope.identity,
          kind: "success",
          message: `${member.email} is now ${nextRole === "ADMIN" ? "an Admin" : "a Member"}.`,
        });
        setRefreshVersion((version) => version + 1);
      }
    } catch (cause) {
      if (mountedRef.current && scopeIsCurrent(openedScope)) {
        setRoleChangeFeedback({
          scope: openedScope.identity,
          kind: "error",
          message: getErrorMessage(cause),
        });
      }
    } finally {
      if (roleChangePendingRef.current === pending) roleChangePendingRef.current = null;
      if (mountedRef.current && scopeIsCurrent(openedScope)) setRoleChangePending(null);
    }
  }, [organizationId, role, scopeIdentity, scopeIsCurrent]);

  const removeMember = useCallback(async (member: OrganizationMember) => {
    if (!organizationId || !currentOrganization || member.status !== "ACTIVE"
        || member.role === "OWNER" || !user || member.userId === user.id) return;
    const allowed = role === "OWNER"
      || (role === "ADMIN" && member.role === "MEMBER");
    if (!allowed || removePendingRef.current?.scope === scopeIdentity
        || roleChangePendingRef.current?.scope === scopeIdentity) return;

    const openedScope: DialogScope = {
      organizationId,
      identity: scopeIdentity,
      generation: scopeRef.current.generation,
    };
    const confirmed = window.confirm(
      `Remove ${member.email} from ${currentOrganization.name}? They will lose access to this organization, but their TeamOS account and other organization memberships will remain.`,
    );
    if (!confirmed) return;

    const pending = { scope: openedScope.identity, membershipId: member.membershipId };
    removePendingRef.current = pending;
    setRoleChangePending(pending);
    setRoleChangeFeedback(null);
    try {
      await organizationMembersApi.remove(openedScope.organizationId, member.membershipId);
      if (mountedRef.current && scopeIsCurrent(openedScope)) {
        setRoleChangeFeedback({
          scope: openedScope.identity,
          kind: "success",
          message: `${member.email} was removed from ${currentOrganization.name}.`,
        });
        setRefreshVersion((version) => version + 1);
      }
    } catch (cause) {
      if (mountedRef.current && scopeIsCurrent(openedScope)) {
        const status = (cause as { response?: { status?: number } } | null)?.response?.status;
        if (status === 404) {
          const refreshedMembers = await loadMembers(openedScope);
          if (mountedRef.current && scopeIsCurrent(openedScope)) {
            if (!refreshedMembers) {
              setRoleChangeFeedback({
                scope: openedScope.identity,
                kind: "error",
                message: "The membership could not be verified because the member list refresh failed.",
              });
            } else if (refreshedMembers.some((item) => item.membershipId === member.membershipId)) {
              setRoleChangeFeedback({
                scope: openedScope.identity,
                kind: "error",
                message: "The membership is still listed. Removal was not confirmed; review the refreshed list.",
              });
            } else {
              setRoleChangeFeedback({
                scope: openedScope.identity,
                kind: "success",
                message: "This membership is no longer present in the organization. The member list is up to date.",
              });
            }
          }
        } else {
          setRoleChangeFeedback({
            scope: openedScope.identity,
            kind: "error",
            message: getErrorMessage(cause),
          });
        }
      }
    } finally {
      if (removePendingRef.current === pending) removePendingRef.current = null;
      if (mountedRef.current && scopeIsCurrent(openedScope)) setRoleChangePending(null);
    }
  }, [organizationId, currentOrganization, role, scopeIdentity, scopeIsCurrent, user, loadMembers]);

  const formattedMembers = useMemo(() => visibleState.members.map((member) => ({
    member,
    joinedAt: formatJoinedAt(member.joinedAt),
  })), [visibleState.members]);

  if (organizationStatus === "loading" || organizationStatus === "idle") {
    return <p role="status" className="text-sm text-slate-400">Loading organization...</p>;
  }
  if (organizationStatus === "error") {
    return <p role="alert" className="text-sm text-red-300">{organizationError}</p>;
  }
  if (!currentOrganization || !organizationId || !canManageMembers) {
    return <Navigate to="/app" replace />;
  }

  return (
    <div className="space-y-6">
      <header className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <p className="flex items-center gap-2 text-sm font-medium text-cyan-400">
            <UsersRound className="h-4 w-4" aria-hidden="true" /> Organization
          </p>
          <h1 className="mt-1 text-2xl font-bold text-white">Members</h1>
          <p className="mt-1 text-sm text-slate-400">People with access to {currentOrganization.name}.</p>
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => void loadMembers({ organizationId, identity: scopeIdentity, generation: scopeRef.current.generation })}
            disabled={visibleState.status === "loading"}
            aria-label="Refresh members"
            className="rounded-lg border border-slate-700 p-2.5 text-slate-300 transition hover:bg-slate-800 disabled:cursor-not-allowed disabled:opacity-50"
          >
            <RefreshCw className="h-4 w-4" aria-hidden="true" />
          </button>
          <button
            type="button"
            onClick={(event) => openDialog(event.currentTarget)}
            className="flex items-center gap-2 rounded-lg bg-violet-500 px-4 py-2.5 text-sm font-semibold text-white shadow-lg shadow-violet-950/30 transition hover:bg-violet-400"
          >
            <UserPlus className="h-4 w-4" aria-hidden="true" /> Add member
          </button>
          <button
            type="button"
            onClick={(event) => openInvitationDialog(event.currentTarget)}
            className="flex items-center gap-2 rounded-lg border border-violet-700/60 px-4 py-2.5 text-sm font-semibold text-violet-200 transition hover:bg-violet-950/40"
          >
            <MailPlus className="h-4 w-4" aria-hidden="true" /> Invite member
          </button>
        </div>
      </header>

      {visibleState.status === "loading" && (
        <section role="status" className="rounded-xl border border-slate-800 bg-slate-900/70 px-5 py-8 text-sm text-slate-400">
          Loading organization members...
        </section>
      )}
      {roleChangeFeedback?.scope === scopeIdentity && (
        <p role={roleChangeFeedback.kind === "error" ? "alert" : "status"}
          className={`rounded-lg border px-4 py-3 text-sm ${roleChangeFeedback.kind === "error"
            ? "border-rose-900/60 bg-rose-950/30 text-rose-200"
            : "border-emerald-900/60 bg-emerald-950/30 text-emerald-200"}`}>
          {roleChangeFeedback.message}
        </p>
      )}
      {visibleState.status === "error" && (
        <section className="rounded-xl border border-rose-900/50 bg-rose-950/20 px-5 py-6">
          <p role="alert" className="text-sm text-rose-200">{visibleState.error}</p>
          <button
            type="button"
            onClick={() => void loadMembers({ organizationId, identity: scopeIdentity, generation: scopeRef.current.generation })}
            className="mt-4 rounded-lg border border-rose-900/60 px-3 py-2 text-sm text-rose-100 hover:bg-rose-950/50"
          >
            Try again
          </button>
        </section>
      )}
      {visibleState.status === "loaded" && visibleState.members.length === 0 && (
        <section className="rounded-xl border border-slate-800 bg-slate-900/70 px-5 py-10 text-center">
          <UsersRound className="mx-auto h-8 w-8 text-slate-600" aria-hidden="true" />
          <h2 className="mt-3 font-semibold text-white">No members yet</h2>
          <p className="mt-1 text-sm text-slate-400">Add an existing TeamOS user to this organization.</p>
        </section>
      )}
      {visibleState.status === "loaded" && visibleState.members.length > 0 && (
        <section aria-label="Organization members" className="overflow-hidden rounded-xl border border-slate-800 bg-slate-900/70">
          <ul className="divide-y divide-slate-800">
            {formattedMembers.map(({ member, joinedAt }) => (
              <li key={member.membershipId} className="flex flex-wrap items-center justify-between gap-3 px-5 py-4">
                <div className="flex min-w-0 items-center gap-3">
                  <span aria-hidden="true" className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full border border-slate-700 bg-slate-800 text-sm font-semibold text-violet-200">
                    {member.email.slice(0, 1).toUpperCase()}
                  </span>
                  <div className="min-w-0">
                    <p className="truncate text-sm font-medium text-slate-100">{member.email}</p>
                    {joinedAt && <p className="mt-0.5 text-xs text-slate-500">Joined {joinedAt}</p>}
                  </div>
                </div>
                <div className="flex flex-wrap items-center justify-end gap-2">
                  <span className="rounded-full border border-slate-700 bg-slate-800/80 px-2.5 py-1 text-xs font-medium text-slate-300">{member.role}</span>
                  <span className={`rounded-full border px-2.5 py-1 text-xs font-medium ${member.status === "ACTIVE"
                    ? "border-emerald-900/60 bg-emerald-950/30 text-emerald-200"
                    : "border-amber-900/60 bg-amber-950/30 text-amber-200"}`}>
                    {member.status === "ACTIVE" ? "Active" : "Suspended"}
                  </span>
                  {role === "OWNER" && member.status === "ACTIVE" && member.role === "MEMBER" && (
                    <button type="button" onClick={() => void changeMemberRole(member, "ADMIN")}
                      disabled={roleChangePending?.scope === scopeIdentity}
                      className="inline-flex items-center gap-1 rounded-md border border-violet-700/60 px-2.5 py-1.5 text-xs font-medium text-violet-200 transition hover:bg-violet-950/40 disabled:cursor-not-allowed disabled:opacity-50">
                      <ArrowUp className="h-3.5 w-3.5" aria-hidden="true" />
                      {roleChangePending?.scope === scopeIdentity && roleChangePending.membershipId === member.membershipId ? "Updating..." : "Promote to Admin"}
                    </button>
                  )}
                  {role === "OWNER" && member.status === "ACTIVE" && member.role === "ADMIN" && (
                    <button type="button" onClick={() => void changeMemberRole(member, "MEMBER")}
                      disabled={roleChangePending?.scope === scopeIdentity}
                      className="inline-flex items-center gap-1 rounded-md border border-slate-700 px-2.5 py-1.5 text-xs font-medium text-slate-300 transition hover:bg-slate-800 disabled:cursor-not-allowed disabled:opacity-50">
                      <ArrowDown className="h-3.5 w-3.5" aria-hidden="true" />
                      {roleChangePending?.scope === scopeIdentity && roleChangePending.membershipId === member.membershipId ? "Updating..." : "Demote to Member"}
                    </button>
                  )}
                  {member.status === "ACTIVE"
                    && member.role !== "OWNER"
                    && member.userId !== user?.id
                    && (role === "OWNER" || (role === "ADMIN" && member.role === "MEMBER")) && (
                    <button type="button" onClick={() => void removeMember(member)}
                      disabled={roleChangePending?.scope === scopeIdentity}
                      aria-label={`Remove ${member.email} from ${currentOrganization.name}`}
                      className="inline-flex items-center gap-1 rounded-md border border-rose-900/60 px-2.5 py-1.5 text-xs font-medium text-rose-200 transition hover:bg-rose-950/40 disabled:cursor-not-allowed disabled:opacity-50">
                      <UserMinus className="h-3.5 w-3.5" aria-hidden="true" />
                      {roleChangePending?.scope === scopeIdentity && roleChangePending.membershipId === member.membershipId ? "Removing..." : "Remove"}
                    </button>
                  )}
                </div>
              </li>
            ))}
          </ul>
        </section>
      )}

      <section
        aria-labelledby="pending-invitations-title"
        className="overflow-hidden rounded-xl border border-slate-800 bg-slate-900/70"
      >
        <header className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-800 px-5 py-4">
          <div>
            <h2 id="pending-invitations-title" className="font-semibold text-white">
              Pending invitations
            </h2>
            <p className="mt-1 text-sm text-slate-400">
              Invitations awaiting a response from members of {currentOrganization.name}.
            </p>
          </div>
          <button
            type="button"
            onClick={() => void loadInvitations({
              organizationId,
              identity: scopeIdentity,
              generation: scopeRef.current.generation,
            })}
            disabled={visibleInvitationsState.status === "loading"}
            aria-label="Refresh pending invitations"
            className="rounded-lg border border-slate-700 p-2.5 text-slate-300 transition hover:bg-slate-800 disabled:cursor-not-allowed disabled:opacity-50"
          >
            <RefreshCw className="h-4 w-4" aria-hidden="true" />
          </button>
        </header>

        {invitationFeedback?.scope === scopeIdentity && (
          <p
            role={invitationFeedback.kind === "error" ? "alert" : "status"}
            className={`mx-5 mt-4 rounded-lg border px-4 py-3 text-sm ${
              invitationFeedback.kind === "error"
                ? "border-rose-900/60 bg-rose-950/30 text-rose-200"
                : invitationFeedback.kind === "success"
                  ? "border-emerald-900/60 bg-emerald-950/30 text-emerald-200"
                  : "border-amber-900/60 bg-amber-950/30 text-amber-200"
            }`}
          >
            {invitationFeedback.message}
          </p>
        )}

        {visibleInvitationsState.status === "loading" && (
          <p role="status" className="px-5 py-8 text-sm text-slate-400">
            Loading pending invitations...
          </p>
        )}
        {visibleInvitationsState.status === "error" && (
          <div className="px-5 py-6">
            <p role="alert" className="text-sm text-rose-200">{visibleInvitationsState.error}</p>
            <button
              type="button"
              onClick={() => void loadInvitations({
                organizationId,
                identity: scopeIdentity,
                generation: scopeRef.current.generation,
              })}
              className="mt-4 rounded-lg border border-rose-900/60 px-3 py-2 text-sm text-rose-100 hover:bg-rose-950/50"
            >
              Try again
            </button>
          </div>
        )}
        {visibleInvitationsState.status === "loaded" && pendingInvitations.length === 0 && (
          <p className="px-5 py-8 text-sm text-slate-400">
            There are no pending invitations.
          </p>
        )}
        {visibleInvitationsState.status === "loaded" && pendingInvitations.length > 0 && (
          <ul className="divide-y divide-slate-800">
            {pendingInvitations.map((invitation) => (
              <li
                key={invitation.invitationId}
                className="flex flex-wrap items-center justify-between gap-4 px-5 py-4"
              >
                <div className="min-w-0 space-y-1">
                  <p className="truncate text-sm font-medium text-slate-100">{invitation.email}</p>
                  <p className="text-xs text-slate-400">
                    Invitation status: {invitation.status}
                    <span className="mx-2" aria-hidden="true">·</span>
                    Delivery: {invitation.deliveryStatus ?? "Unavailable"}
                  </p>
                  <p className="text-xs text-slate-500">
                    Expires {formatInvitationExpiry(invitation.expiresAt)}
                  </p>
                </div>
                <div className="flex flex-wrap items-center gap-2">
                  {invitation.status === "PENDING" && invitation.deliveryStatus === "FAILED" && (
                    <button
                      type="button"
                      onClick={() => void resendInvitation(invitation)}
                      disabled={invitationActionPending?.scope === scopeIdentity}
                      aria-label={`Resend invitation email to ${invitation.email}`}
                      className="rounded-lg border border-violet-700/60 px-3 py-2 text-sm font-medium text-violet-200 transition hover:bg-violet-950/40 disabled:cursor-not-allowed disabled:opacity-50"
                    >
                      {invitationActionPending?.scope === scopeIdentity
                        && invitationActionPending.invitationId === invitation.invitationId
                        && invitationActionPending.action === "resend"
                        ? "Queueing resend..."
                        : "Resend email"}
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={() => void cancelInvitation(invitation)}
                    disabled={invitationActionPending?.scope === scopeIdentity}
                    aria-label={`Cancel invitation to ${invitation.email}`}
                    className="rounded-lg border border-rose-900/60 px-3 py-2 text-sm font-medium text-rose-200 transition hover:bg-rose-950/40 disabled:cursor-not-allowed disabled:opacity-50"
                  >
                    {invitationActionPending?.scope === scopeIdentity
                      && invitationActionPending.invitationId === invitation.invitationId
                      && invitationActionPending.action === "cancel"
                      ? "Cancelling..."
                      : "Cancel invitation"}
                  </button>
                </div>
              </li>
            ))}
          </ul>
        )}
      </section>

      {dialogIsOpen && dialogScope && <AddOrganizationMemberModal
        key={`${dialogScope.organizationId}:${dialogScope.generation}`}
        organizationId={dialogScope.organizationId}
        onClose={closeDialog}
        onAdd={addMember}
        returnFocusTo={returnFocusToRef.current}
      />}
      {invitationDialogIsOpen && invitationDialogScope && <CreateOrganizationInvitationModal
        key={`${invitationDialogScope.organizationId}:${invitationDialogScope.generation}`}
        organizationId={invitationDialogScope.organizationId}
        onClose={closeInvitationDialog}
        onCreate={createInvitation}
        returnFocusTo={returnFocusToRef.current}
      />}
    </div>
  );
}

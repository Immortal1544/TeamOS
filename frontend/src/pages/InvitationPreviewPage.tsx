import { useEffect, useRef, useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { invitationsApi, type InvitationPreviewResponse } from "../api/invitations";
import { useAuth } from "../auth/AuthContext";
import { useInvitationFlow } from "../invitation/InvitationFlowContext";
import { useOrganization } from "../organization/OrganizationContext";

type PreviewState =
  | { status: "loading" }
  | { status: "loaded"; preview: InvitationPreviewResponse }
  | { status: "missing" | "unavailable" }
  | { status: "error"; message: string };

type AcceptanceState =
  | { status: "idle" | "submitting" | "unavailable" | "already-member" | "unauthenticated" }
  | { status: "error"; message: string }
  | { status: "accepted"; organizationRefresh: "loading" | "complete" | "failed" };

function responseStatus(cause: unknown) {
  return (cause as { response?: { status?: number } } | null)?.response?.status;
}

function hasHttpResponse(cause: unknown) {
  return !!(cause as { response?: unknown } | null)?.response;
}

function formatExpiry(value: string) {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "Expiry date unavailable";
  return new Intl.DateTimeFormat(undefined, {
    dateStyle: "long",
    timeStyle: "short",
  }).format(date);
}

export function InvitationPreviewPage() {
  const navigate = useNavigate();
  const { status: authStatus } = useAuth();
  const { refreshOrganizations } = useOrganization();
  const { pendingInvitationToken, clearPendingInvitation } = useInvitationFlow();
  const [previewState, setPreviewState] = useState<PreviewState>({ status: "loading" });
  const [acceptanceState, setAcceptanceState] = useState<AcceptanceState>({ status: "idle" });
  const [retryAttempt, setRetryAttempt] = useState(0);
  const requestedTokenRef = useRef<string | null>(null);
  const requestedAttemptRef = useRef(-1);
  const requestGenerationRef = useRef(0);
  const acceptanceGenerationRef = useRef(0);
  const acceptingRef = useRef(false);
  const mountedRef = useRef(false);
  const pendingTokenRef = useRef(pendingInvitationToken);
  const observedTokenRef = useRef(pendingInvitationToken);
  const previousAuthStatusRef = useRef(authStatus);
  pendingTokenRef.current = pendingInvitationToken;

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      acceptanceGenerationRef.current += 1;
    };
  }, []);

  useEffect(() => {
    if (!pendingInvitationToken) {
      observedTokenRef.current = null;
      return;
    }
    if (observedTokenRef.current !== pendingInvitationToken) {
      observedTokenRef.current = pendingInvitationToken;
      acceptanceGenerationRef.current += 1;
      acceptingRef.current = false;
      setAcceptanceState({ status: "idle" });
    }
  }, [pendingInvitationToken]);

  useEffect(() => {
    const wasUnauthenticated = previousAuthStatusRef.current === "unauthenticated";
    previousAuthStatusRef.current = authStatus;
    if (wasUnauthenticated
      && authStatus === "authenticated"
      && acceptanceState.status === "unauthenticated") {
      setAcceptanceState({ status: "idle" });
    }
  }, [acceptanceState.status, authStatus]);

  useEffect(() => {
    if (!pendingInvitationToken) {
      requestGenerationRef.current += 1;
      requestedTokenRef.current = null;
      requestedAttemptRef.current = -1;
      setPreviewState((current) =>
        current.status === "loaded" || current.status === "unavailable"
          ? current
          : { status: "missing" });
      return;
    }

    if (requestedTokenRef.current === pendingInvitationToken
      && requestedAttemptRef.current === retryAttempt) {
      return;
    }

    requestedTokenRef.current = pendingInvitationToken;
    requestedAttemptRef.current = retryAttempt;
    const requestGeneration = ++requestGenerationRef.current;
    setPreviewState({ status: "loading" });

    void invitationsApi.preview(pendingInvitationToken)
      .then((preview) => {
        if (requestGeneration === requestGenerationRef.current) {
          setPreviewState({ status: "loaded", preview });
        }
      })
      .catch((cause: unknown) => {
        if (requestGeneration !== requestGenerationRef.current) return;

        const status = responseStatus(cause);
        if (status === 404) {
          clearPendingInvitation();
          setPreviewState({ status: "unavailable" });
        } else if (!hasHttpResponse(cause)) {
          setPreviewState({
            status: "error",
            message: "Unable to reach the server. Check your connection and try again.",
          });
        } else if (status !== undefined && status >= 500) {
          setPreviewState({
            status: "error",
            message: "The invitation service is temporarily unavailable. Please try again.",
          });
        } else {
          setPreviewState({
            status: "error",
            message: "We couldn't verify this invitation. Please try again.",
          });
        }
      });
  }, [clearPendingInvitation, pendingInvitationToken, retryAttempt]);

  async function acceptInvitation() {
    const token = pendingInvitationToken;
    if (!token || acceptingRef.current) return;
    if (authStatus !== "authenticated") {
      setAcceptanceState({ status: "unauthenticated" });
      return;
    }

    acceptingRef.current = true;
    const requestGeneration = ++acceptanceGenerationRef.current;
    setAcceptanceState({ status: "submitting" });

    const isCurrentRequest = () =>
      mountedRef.current
      && requestGeneration === acceptanceGenerationRef.current
      && pendingTokenRef.current === token;

    try {
      const confirmed = await invitationsApi.accept(token);
      if (!isCurrentRequest()) return;
      if (!confirmed) {
        setAcceptanceState({
          status: "error",
          message: "We couldn't confirm acceptance. Please try again.",
        });
        return;
      }

      clearPendingInvitation();
      setAcceptanceState({ status: "accepted", organizationRefresh: "loading" });

      let organizationRefresh: "complete" | "failed";
      try {
        organizationRefresh = await refreshOrganizations() ? "complete" : "failed";
      } catch {
        organizationRefresh = "failed";
      }
      if (mountedRef.current && requestGeneration === acceptanceGenerationRef.current) {
        setAcceptanceState({ status: "accepted", organizationRefresh });
      }
    } catch (cause: unknown) {
      if (!isCurrentRequest()) return;

      const status = responseStatus(cause);
      if (status === 404) {
        clearPendingInvitation();
        setAcceptanceState({ status: "unavailable" });
      } else if (status === 409) {
        clearPendingInvitation();
        setAcceptanceState({ status: "already-member" });
      } else if (status === 401) {
        setAcceptanceState({ status: "unauthenticated" });
      } else if (!hasHttpResponse(cause)) {
        setAcceptanceState({
          status: "error",
          message: "Unable to reach the server. Check your connection and try again.",
        });
      } else if (status !== undefined && status >= 500) {
        setAcceptanceState({
          status: "error",
          message: "The invitation service is temporarily unavailable. Please try again.",
        });
      } else {
        setAcceptanceState({
          status: "error",
          message: "We couldn't accept this invitation. Please try again.",
        });
      }
    } finally {
      if (requestGeneration === acceptanceGenerationRef.current) {
        acceptingRef.current = false;
      }
    }
  }

  function abandonInvitation() {
    clearPendingInvitation();
    navigate("/", { replace: true });
  }

  function retryPreview() {
    setPreviewState({ status: "loading" });
    setRetryAttempt((attempt) => attempt + 1);
  }

  function retryAcceptance() {
    void acceptInvitation();
  }

  return (
    <main className="flex min-h-screen items-center justify-center bg-slate-950 px-6 py-10 text-slate-100">
      <section className="w-full max-w-xl space-y-6 rounded-2xl border border-slate-800 bg-slate-900 p-8">
        <header>
          <Link to="/" className="text-sm text-cyan-400 hover:text-cyan-300">TeamOS</Link>
          <p className="mt-5 text-xs font-semibold uppercase tracking-[0.2em] text-violet-300">
            Organization invitation
          </p>
          <h1 className="mt-1 text-2xl font-bold text-white">Review your invitation</h1>
        </header>

        {previewState.status === "loading" && (
          <p role="status" className="rounded-lg border border-slate-800 bg-slate-950/60 p-4 text-sm text-slate-300">
            Checking invitation...
          </p>
        )}

        {(previewState.status === "missing" || previewState.status === "unavailable") && (
          <div className="space-y-4">
            <p role="alert" className="rounded-lg border border-amber-900/60 bg-amber-950/30 p-4 text-sm text-amber-200">
              This invitation is unavailable. It may be invalid, expired, revoked, or already accepted.
            </p>
            <button
              type="button"
              onClick={abandonInvitation}
              className="rounded-lg border border-slate-700 px-4 py-2.5 text-sm font-medium text-slate-200 hover:bg-slate-800"
            >
              Return to TeamOS
            </button>
          </div>
        )}

        {previewState.status === "error" && (
          <div className="space-y-4">
            <p role="alert" className="rounded-lg border border-rose-900/60 bg-rose-950/40 p-4 text-sm text-rose-200">
              {previewState.message}
            </p>
            <div className="flex flex-wrap gap-3">
              <button
                type="button"
                onClick={retryPreview}
                className="rounded-lg bg-violet-500 px-4 py-2.5 text-sm font-semibold text-white hover:bg-violet-400"
              >
                Try again
              </button>
              <button
                type="button"
                onClick={abandonInvitation}
                className="rounded-lg border border-slate-700 px-4 py-2.5 text-sm font-medium text-slate-200 hover:bg-slate-800"
              >
                Return to TeamOS
              </button>
            </div>
          </div>
        )}

        {previewState.status === "loaded" && (
          <>
            <section aria-label="Invitation details" className="space-y-3 rounded-xl border border-slate-800 bg-slate-950/60 p-5">
              <p className="text-sm text-slate-400">You have been invited to join</p>
              <h2 className="text-xl font-semibold text-white">{previewState.preview.organizationName}</h2>
              <p className="text-sm text-slate-300">Role: {previewState.preview.role}</p>
              <p className="text-sm text-slate-400">
                Expires {formatExpiry(previewState.preview.expiresAt)}
              </p>
            </section>
            {acceptanceState.status === "accepted" && (
              <section className="space-y-3 rounded-lg border border-emerald-900/60 bg-emerald-950/30 p-4">
                <p role="status" className="text-sm text-emerald-200">
                  Invitation accepted. You are now a member of {previewState.preview.organizationName}.
                </p>
                {acceptanceState.organizationRefresh === "loading" && (
                  <p role="status" className="text-sm text-slate-300">
                    Refreshing your organization list...
                  </p>
                )}
                {acceptanceState.organizationRefresh === "failed" && (
                  <p role="alert" className="text-sm text-amber-200">
                    Your invitation was accepted, but your organization list could not be refreshed.
                    You can continue to TeamOS and refresh it later.
                  </p>
                )}
                {acceptanceState.organizationRefresh === "complete" && (
                  <p className="text-sm text-slate-300">
                    Your organization list is up to date.
                  </p>
                )}
                <Link
                  to="/app"
                  className="inline-flex rounded-lg bg-emerald-500 px-4 py-2.5 text-sm font-semibold text-slate-950 hover:bg-emerald-400"
                >
                  Open TeamOS
                </Link>
              </section>
            )}

            {acceptanceState.status === "unavailable" && (
              <section className="space-y-3">
                <p role="alert" className="rounded-lg border border-amber-900/60 bg-amber-950/30 p-4 text-sm text-amber-200">
                  This invitation is unavailable. It may be invalid, expired, revoked, already accepted, or not intended for this account.
                </p>
                <button
                  type="button"
                  onClick={abandonInvitation}
                  className="rounded-lg border border-slate-700 px-4 py-2.5 text-sm font-medium text-slate-200 hover:bg-slate-800"
                >
                  Return to TeamOS
                </button>
              </section>
            )}

            {acceptanceState.status === "already-member" && (
              <section className="space-y-3 rounded-lg border border-amber-900/60 bg-amber-950/30 p-4">
                <p role="status" className="text-sm text-amber-200">
                  This account already has a membership in the organization.
                </p>
                <Link
                  to="/app"
                  className="inline-flex rounded-lg bg-cyan-500 px-4 py-2.5 text-sm font-semibold text-slate-950 hover:bg-cyan-400"
                >
                  Continue to TeamOS
                </Link>
              </section>
            )}

            {acceptanceState.status === "unauthenticated" && (
              <p role="status" className="rounded-lg border border-cyan-900/60 bg-cyan-950/30 p-4 text-sm text-cyan-100">
                Sign in to accept this invitation. Your invitation will remain available.
              </p>
            )}

            {acceptanceState.status === "submitting" && (
              <p role="status" className="rounded-lg border border-slate-800 bg-slate-950/60 p-4 text-sm text-slate-300">
                Accepting invitation...
              </p>
            )}

            {acceptanceState.status === "error" && (
              <p role="alert" className="rounded-lg border border-rose-900/60 bg-rose-950/40 p-4 text-sm text-rose-200">
                {acceptanceState.message}
              </p>
            )}

            {acceptanceState.status !== "accepted"
              && acceptanceState.status !== "unavailable"
              && acceptanceState.status !== "already-member"
              && (
                <nav aria-label="Invitation next steps" className="flex flex-wrap gap-3">
                  {pendingInvitationToken
                    && authStatus === "authenticated"
                    && acceptanceState.status === "idle"
                    && (
                      <button
                        type="button"
                        onClick={() => void acceptInvitation()}
                        disabled={acceptingRef.current}
                        className="rounded-lg bg-violet-500 px-4 py-2.5 text-sm font-semibold text-white hover:bg-violet-400 disabled:cursor-not-allowed disabled:opacity-60"
                      >
                        Accept invitation
                      </button>
                    )}
                  {pendingInvitationToken
                    && authStatus !== "authenticated"
                    && (
                      <Link
                        to="/login"
                        className="rounded-lg bg-cyan-500 px-4 py-2.5 text-sm font-semibold text-slate-950 hover:bg-cyan-400"
                      >
                        Sign in
                      </Link>
                    )}
                  {pendingInvitationToken
                    && acceptanceState.status === "unauthenticated"
                    && authStatus === "authenticated"
                    && (
                      <Link
                        to="/login"
                        className="rounded-lg bg-cyan-500 px-4 py-2.5 text-sm font-semibold text-slate-950 hover:bg-cyan-400"
                      >
                        Sign in again
                      </Link>
                    )}
                  {pendingInvitationToken
                    && authStatus !== "authenticated"
                    && acceptanceState.status === "idle"
                    && (
                      <Link
                        to="/invitations/register"
                        className="rounded-lg border border-violet-700/60 px-4 py-2.5 text-sm font-semibold text-violet-200 hover:bg-violet-950/40"
                      >
                        Create an account
                      </Link>
                    )}
                  {pendingInvitationToken
                    && acceptanceState.status === "error"
                    && authStatus === "authenticated"
                    && (
                      <button
                        type="button"
                        onClick={retryAcceptance}
                        className="rounded-lg bg-violet-500 px-4 py-2.5 text-sm font-semibold text-white hover:bg-violet-400"
                      >
                        Retry acceptance
                      </button>
                    )}
                  {acceptanceState.status !== "submitting" && (
                    <button
                      type="button"
                      onClick={abandonInvitation}
                      className="rounded-lg border border-slate-700 px-4 py-2.5 text-sm font-medium text-slate-200 hover:bg-slate-800"
                    >
                      Leave invitation
                    </button>
                  )}
                </nav>
              )}
          </>
        )}
      </section>
    </main>
  );
}

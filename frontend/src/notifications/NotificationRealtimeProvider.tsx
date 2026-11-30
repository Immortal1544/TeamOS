import { Client, ReconnectionTimeMode, type IFrame, type IMessage, type StompSubscription } from "@stomp/stompjs";
import { createContext, useCallback, useContext, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { authApi } from "../api/auth";
import { useAuth } from "../auth/AuthContext";
import { useOrganization } from "../organization/OrganizationContext";

export interface NotificationCreatedEvent {
  notificationId: string;
}

export type RealtimeConnectionStatus = "idle" | "connecting" | "connected" | "reconnecting" | "error";

interface NotificationRealtimeContextValue {
  status: RealtimeConnectionStatus;
  error: string | null;
  addNotificationListener(listener: (event: NotificationCreatedEvent) => void): () => void;
}

const NotificationRealtimeContext = createContext<NotificationRealtimeContextValue | null>(null);
const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function NotificationRealtimeProvider({ children }: { children: ReactNode }) {
  const { user, status: authStatus } = useAuth();
  const { activeOrganization } = useOrganization();
  const userId = authStatus === "authenticated" ? user?.id ?? null : null;
  const organizationId = authStatus === "authenticated" ? activeOrganization?.id ?? null : null;
  const scopeKey = userId && organizationId ? `${userId}/${organizationId}` : null;
  const [status, setStatus] = useState<RealtimeConnectionStatus>("idle");
  const [error, setError] = useState<string | null>(null);
  const listeners = useRef(new Set<(event: NotificationCreatedEvent) => void>());
  const currentScopeKey = useRef(scopeKey);
  const lifecycleQueue = useRef<Promise<void>>(Promise.resolve());

  useLayoutEffect(() => {
    currentScopeKey.current = scopeKey;
  }, [scopeKey]);

  const addNotificationListener = useCallback((listener: (event: NotificationCreatedEvent) => void) => {
    listeners.current.add(listener);
    return () => { listeners.current.delete(listener); };
  }, []);

  useEffect(() => {
    if (!userId || !organizationId) {
      setStatus("idle");
      setError(null);
      return;
    }

    if (!UUID_PATTERN.test(userId) || !UUID_PATTERN.test(organizationId)) {
      setStatus("error");
      setError("Real-time notifications are unavailable for this account or organization.");
      return;
    }

    let active = true;
    let subscription: StompSubscription | null = null;
    let stompConnected = false;
    let subscriptionAttemptWindowOpen = false;
    let subscriptionRetryDelay = 1_000;
    let subscriptionRetryTimer: ReturnType<typeof setTimeout> | null = null;
    let subscriptionAttemptTimer: ReturnType<typeof setTimeout> | null = null;
    let csrfRetryTimer: ReturnType<typeof setTimeout> | null = null;
    let cancelCsrfDelay: (() => void) | null = null;
    let subscriptionRecoveryScheduled = false;
    const csrfController = new AbortController();
    const isCurrentScope = () => active && currentScopeKey.current === scopeKey;
    setStatus("connecting");
    setError(null);

    const destination = `/topic/organizations/${organizationId}/users/${userId}/notifications`;
    let brokerURL: string;
    try {
      brokerURL = resolveWebSocketUrl();
    } catch {
      setStatus("error");
      setError("Real-time notifications are unavailable because the WebSocket URL is invalid.");
      return;
    }
    const enqueueLifecycle = (operation: () => Promise<void>) => {
      const queued = lifecycleQueue.current.then(operation, operation);
      lifecycleQueue.current = queued.catch(() => undefined);
      return queued;
    };
    const deactivateThroughLifecycle = (targetClient: Client) => enqueueLifecycle(async () => {
      await targetClient.deactivate();
    });

    const waitForCsrfRetry = (delay: number) => new Promise<void>((resolve) => {
      let completed = false;
      const finish = () => {
        if (completed) return;
        completed = true;
        if (csrfRetryTimer !== null) clearTimeout(csrfRetryTimer);
        csrfRetryTimer = null;
        if (cancelCsrfDelay === finish) cancelCsrfDelay = null;
        resolve();
      };
      cancelCsrfDelay = finish;
      csrfRetryTimer = setTimeout(finish, delay);
    });

    async function prepareConnect(connectingClient: Client) {
      const retryDelays = [500, 1_000, 2_000];
      for (let attempt = 0; attempt <= retryDelays.length; attempt += 1) {
        if (!isCurrentScope() || csrfController.signal.aborted) {
          await deactivateThroughLifecycle(connectingClient);
          return;
        }

        try {
          const csrf = await authApi.csrf(csrfController.signal);
          if (!isCurrentScope() || csrfController.signal.aborted) {
            await deactivateThroughLifecycle(connectingClient);
            return;
          }
          if (!csrf.headerName.trim() || !csrf.token.trim()) {
            throw new Error("CSRF response did not contain a token and header name");
          }
          connectingClient.connectHeaders = { [csrf.headerName]: csrf.token };
          return;
        } catch (requestError) {
          if (!isCurrentScope() || csrfController.signal.aborted) {
            await deactivateThroughLifecycle(connectingClient);
            return;
          }

          const unauthorized = isUnauthorizedError(requestError);
          if (unauthorized || attempt === retryDelays.length) {
            setStatus("error");
            setError(unauthorized
              ? "Sign in again to restore real-time notifications."
              : "Unable to prepare a secure real-time connection. Please try again later.");
            // Deactivation goes through the same queue as scope cleanup and
            // recovery. STOMP.js checks active after beforeConnect resolves.
            await deactivateThroughLifecycle(connectingClient);
            return;
          }

          setStatus("reconnecting");
          setError("Unable to prepare a secure real-time connection. Retrying…");
          await waitForCsrfRetry(retryDelays[attempt]);
        }
      }
    }

    const scheduleSubscriptionRecovery = () => {
      if (subscriptionRecoveryScheduled || !isCurrentScope()) return;
      subscriptionRecoveryScheduled = true;
      const delay = subscriptionRetryDelay;
      subscriptionRetryDelay = Math.min(subscriptionRetryDelay * 2, 15_000);
      setStatus("reconnecting");
      setError("The real-time notification subscription was rejected. Retrying securely…");

      void enqueueLifecycle(async () => {
        await client.deactivate();
        if (!isCurrentScope()) return;
        subscriptionRetryTimer = setTimeout(() => {
          subscriptionRetryTimer = null;
          subscriptionRecoveryScheduled = false;
          void enqueueLifecycle(async () => {
            if (isCurrentScope()) client.activate();
          }).catch(() => {
            if (isCurrentScope()) {
              setStatus("error");
              setError("The real-time notification connection could not be restarted.");
            }
          });
        }, delay);
      }).catch(() => {
        if (isCurrentScope()) {
          subscriptionRecoveryScheduled = false;
          setStatus("error");
          setError("The real-time notification connection could not be restarted.");
        }
      });
    };

    const client = new Client({
      brokerURL,
      reconnectDelay: 1_000,
      maxReconnectDelay: 15_000,
      reconnectTimeMode: ReconnectionTimeMode.EXPONENTIAL,
      connectionTimeout: 10_000,
      debug: () => undefined,
      beforeConnect: prepareConnect,
      onConnect: () => {
        if (!isCurrentScope() || subscription) return;
        stompConnected = true;
        setStatus("connected"); // STOMP transport is connected; SUBSCRIBE is not acknowledged.
        setError(null);
        subscription = client.subscribe(destination, handleNotificationMessage);
        // STOMP ERROR has no field identifying the failed command. Keep a
        // short correlation window after this sole client operation; outside
        // it, even "Access Denied" is treated as an ambiguous protocol error.
        subscriptionAttemptWindowOpen = true;
        subscriptionAttemptTimer = setTimeout(() => {
          subscriptionAttemptTimer = null;
          subscriptionAttemptWindowOpen = false;
        }, 10_000);
      },
      onStompError: (frame: IFrame) => {
        if (!isCurrentScope()) return;
        if (subscriptionRecoveryScheduled) return;
        if (isSubscriptionAuthorizationError(frame, subscriptionAttemptWindowOpen)) {
          scheduleSubscriptionRecovery();
          return;
        }
        setStatus("reconnecting");
        setError("The real-time notification server rejected a STOMP operation. Reconnecting…");
        // Ambiguous ERROR frames are deliberately not classified as
        // subscription denials. Force the transport closed so STOMP.js can
        // apply its normal reconnect policy.
        void enqueueLifecycle(async () => {
          if (isCurrentScope()) client.forceDisconnect();
        }).catch(() => undefined);
      },
      onWebSocketError: () => {
        if (isCurrentScope()) {
          setStatus("reconnecting");
          setError("The real-time notification connection is unavailable. Retrying…");
        }
      },
      onWebSocketClose: () => {
        subscription = null;
        subscriptionAttemptWindowOpen = false;
        if (subscriptionAttemptTimer !== null) clearTimeout(subscriptionAttemptTimer);
        subscriptionAttemptTimer = null;
        stompConnected = false;
        if (isCurrentScope()) {
          setStatus("reconnecting");
          setError("The real-time notification connection was interrupted. Reconnecting…");
        }
      },
    });

    function handleNotificationMessage(message: IMessage) {
      if (!isCurrentScope()) return;
      const event = parseNotificationCreatedEvent(message.body);
      if (!event) return;
      for (const listener of listeners.current) {
        try {
          listener(event);
        } catch {
          // A consumer callback must not interrupt delivery to other listeners.
        }
      }
    }

    void enqueueLifecycle(async () => {
      if (isCurrentScope()) client.activate();
    }).catch(() => {
      if (isCurrentScope()) {
        setStatus("error");
        setError("The real-time notification connection could not be started.");
      }
    });
    return () => {
      active = false;
      csrfController.abort();
      cancelCsrfDelay?.();
      if (subscriptionRetryTimer !== null) clearTimeout(subscriptionRetryTimer);
      subscriptionRetryTimer = null;
      if (subscriptionAttemptTimer !== null) clearTimeout(subscriptionAttemptTimer);
      subscriptionAttemptTimer = null;
      try {
        subscription?.unsubscribe();
      } catch {
        // The transport may already have closed during a scope transition.
      }
      subscription = null;
      void enqueueLifecycle(async () => {
        await client.deactivate();
      }).catch(() => undefined);
    };
  }, [userId, organizationId, scopeKey]);

  const value = useMemo(() => ({ status, error, addNotificationListener }), [status, error, addNotificationListener]);
  return <NotificationRealtimeContext.Provider value={value}>{children}</NotificationRealtimeContext.Provider>;
}

function isUnauthorizedError(error: unknown): boolean {
  if (typeof error !== "object" || error === null || !("response" in error)) return false;
  const response = error.response;
  return typeof response === "object" && response !== null && "status" in response && response.status === 401;
}

function isSubscriptionAuthorizationError(frame: IFrame, subscriptionAttemptWindowOpen: boolean): boolean {
  // Spring Security's default authorization denial is an AccessDeniedException
  // with message "Access Denied". Spring's default STOMP error handler emits it
  // in the ERROR message header and uses an empty body. STOMP does not identify
  // the rejected command, so this is only a time-bounded correlation heuristic,
  // not proof that SUBSCRIBE was the rejected command.
  return subscriptionAttemptWindowOpen
    && frame.headers.message?.trim() === "Access Denied"
    && frame.body.length === 0;
}

export function useNotificationRealtime() {
  const context = useContext(NotificationRealtimeContext);
  if (!context) throw new Error("useNotificationRealtime must be used within NotificationRealtimeProvider");
  return context;
}

function parseNotificationCreatedEvent(body: string): NotificationCreatedEvent | null {
  try {
    const payload: unknown = JSON.parse(body);
    if (typeof payload !== "object" || payload === null || !("notificationId" in payload)) return null;
    const notificationId = payload.notificationId;
    return typeof notificationId === "string" && UUID_PATTERN.test(notificationId)
      ? { notificationId }
      : null;
  } catch {
    return null;
  }
}

function resolveWebSocketUrl() {
  const configuredUrl = import.meta.env.VITE_WS_URL?.trim();
  const apiBaseUrl = import.meta.env.VITE_API_BASE_URL?.trim();
  const url = configuredUrl
    ? new URL(configuredUrl, window.location.origin)
    : new URL("/ws", new URL(apiBaseUrl || window.location.origin, window.location.origin));

  if (url.protocol === "https:") url.protocol = "wss:";
  else if (url.protocol === "http:") url.protocol = "ws:";
  if (url.protocol !== "ws:" && url.protocol !== "wss:") {
    throw new Error("WebSocket URL must use ws or wss");
  }
  return url.toString();
}

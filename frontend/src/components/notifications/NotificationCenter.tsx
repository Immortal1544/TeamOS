import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { Bell, Check, CheckCheck, ChevronDown, LoaderCircle, X } from "lucide-react";
import { getErrorMessage } from "../../api/client";
import { notificationsApi, type Notification } from "../../api/notifications";
import { useNotificationRealtime } from "../../notifications/NotificationRealtimeProvider";

const PAGE_SIZE = 20;
const REALTIME_REFRESH_DEBOUNCE_MS = 200;

interface NotificationState {
  organizationId: string | null;
  items: Notification[];
  page: number;
  hasNext: boolean;
  listLoading: boolean;
  moreLoading: boolean;
  listError: string | null;
  unreadCount: number | null;
  countLoading: boolean;
  countError: string | null;
  mutationError: string | null;
  mutatingIds: Set<string>;
  markingAll: boolean;
}

const emptyState = (organizationId: string | null): NotificationState => ({
  organizationId,
  items: [],
  page: 0,
  hasNext: false,
  listLoading: false,
  moreLoading: false,
  listError: null,
  unreadCount: null,
  countLoading: false,
  countError: null,
  mutationError: null,
  mutatingIds: new Set(),
  markingAll: false,
});

export function NotificationCenter({ organizationId }: { organizationId: string | null }) {
  const { status: realtimeStatus, addNotificationListener } = useNotificationRealtime();
  const [state, setState] = useState(() => emptyState(organizationId));
  const [open, setOpen] = useState(false);
  const [openOrganizationId, setOpenOrganizationId] = useState<string | null>(null);
  const openOrganizationRef = useRef<string | null>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const panelRef = useRef<HTMLDivElement>(null);
  const mounted = useRef(false);
  const currentOrganizationId = useRef(organizationId);
  const organizationGeneration = useRef(0);
  const listGeneration = useRef(0);
  const countGeneration = useRef(0);
  const successfulMarkAllGeneration = useRef(0);
  const realtimeRefreshTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const pendingRealtimeListRefresh = useRef(false);

  useLayoutEffect(() => {
    if (currentOrganizationId.current !== organizationId) {
      currentOrganizationId.current = organizationId;
      organizationGeneration.current += 1;
      listGeneration.current += 1;
      countGeneration.current += 1;
      successfulMarkAllGeneration.current += 1;
    }
  }, [organizationId]);

  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
      clearRealtimeRefreshTimer();
      pendingRealtimeListRefresh.current = false;
      organizationGeneration.current += 1;
      listGeneration.current += 1;
      countGeneration.current += 1;
      successfulMarkAllGeneration.current += 1;
    };
  }, []);

  useEffect(() => {
    listGeneration.current += 1;
    countGeneration.current += 1;
    clearRealtimeRefreshTimer();
    pendingRealtimeListRefresh.current = false;
    if (!organizationId) {
      successfulMarkAllGeneration.current += 1;
      setState(emptyState(null));
      setOpen(false);
      setOpenOrganizationId(null);
      openOrganizationRef.current = null;
      return;
    }

    setState({ ...emptyState(organizationId), countLoading: true });
    void refreshUnreadCount(organizationId);

    setOpen(false);
    setOpenOrganizationId(null);
    openOrganizationRef.current = null;
    return () => {
      clearRealtimeRefreshTimer();
      pendingRealtimeListRefresh.current = false;
      listGeneration.current += 1;
      countGeneration.current += 1;
    };
  }, [organizationId]);

  useEffect(() => {
    if (!organizationId) return;
    const listenerOrganizationGeneration = organizationGeneration.current;
    return addNotificationListener(() => {
      if (currentOrganizationId.current !== organizationId
        || organizationGeneration.current !== listenerOrganizationGeneration) return;
      scheduleRealtimeRefresh(organizationId);
    });
  }, [organizationId, addNotificationListener]);

  useEffect(() => {
    if (realtimeStatus === "connected" && organizationId) {
      // This only schedules an authoritative REST refresh. On an organization
      // switch, the status may still describe the previous transport scope;
      // it is not evidence that the new STOMP subscription is established.
      scheduleRealtimeRefresh(organizationId);
    }
  }, [realtimeStatus, organizationId]);

  useEffect(() => {
    if (!open || !organizationId || openOrganizationId !== organizationId) return;
    const requestGeneration = refreshFirstPage(organizationId);
    return () => {
      if (listGeneration.current === requestGeneration) listGeneration.current += 1;
    };
  }, [open, openOrganizationId, organizationId]);

  useEffect(() => {
    if (!open || openOrganizationId !== organizationId) return;

    function onPointerDown(event: PointerEvent) {
      if (event.target instanceof Node
        && !panelRef.current?.contains(event.target)
        && !triggerRef.current?.contains(event.target)) {
        closePanel();
      }
    }
    function onKeyDown(event: KeyboardEvent) {
      if (event.key === "Escape") {
        event.preventDefault();
        closePanel(true);
      }
      if (event.key === "ArrowDown" || event.key === "ArrowUp") {
        const rows = panelRef.current?.querySelectorAll<HTMLButtonElement>("[data-notification-row]");
        if (!rows?.length) return;
        const focusedIndex = Array.from(rows).indexOf(document.activeElement as HTMLButtonElement);
        const nextIndex = event.key === "ArrowDown"
          ? focusedIndex < 0 ? 0 : Math.min(focusedIndex + 1, rows.length - 1)
          : Math.max(focusedIndex < 0 ? rows.length - 1 : focusedIndex - 1, 0);
        event.preventDefault();
        rows[nextIndex].focus();
      }
    }

    document.addEventListener("pointerdown", onPointerDown);
    document.addEventListener("keydown", onKeyDown);
    return () => {
      document.removeEventListener("pointerdown", onPointerDown);
      document.removeEventListener("keydown", onKeyDown);
    };
  }, [open, openOrganizationId, organizationId]);

  const visibleState = state.organizationId === organizationId
    ? state
    : { ...emptyState(organizationId), countLoading: organizationId !== null };

  function closePanel(restoreFocus = false) {
    listGeneration.current += 1;
    pendingRealtimeListRefresh.current = false;
    openOrganizationRef.current = null;
    setOpen(false);
    setOpenOrganizationId(null);
    setState((current) => current.organizationId === currentOrganizationId.current
      ? { ...current, listLoading: false, moreLoading: false }
      : current);
    if (restoreFocus) triggerRef.current?.focus();
  }

  function clearRealtimeRefreshTimer() {
    if (realtimeRefreshTimer.current !== null) clearTimeout(realtimeRefreshTimer.current);
    realtimeRefreshTimer.current = null;
  }

  function scheduleRealtimeRefresh(targetOrganizationId: string, refreshCount = true) {
    clearRealtimeRefreshTimer();
    const requestOrganizationGeneration = organizationGeneration.current;
    const refreshList = openOrganizationRef.current === targetOrganizationId;
    if (refreshList) pendingRealtimeListRefresh.current = true;
    realtimeRefreshTimer.current = setTimeout(() => {
      realtimeRefreshTimer.current = null;
      if (!mounted.current || currentOrganizationId.current !== targetOrganizationId
        || organizationGeneration.current !== requestOrganizationGeneration) return;

      // Always honor the refresh intent. If a read mutation or another list
      // request advances its generation during the debounce, starting these
      // fresh REST requests now is safe: mutation handlers invalidate any
      // responses that began before their successful write.
      if (refreshCount) void refreshUnreadCount(targetOrganizationId);
      if (refreshList && openOrganizationRef.current === targetOrganizationId) {
        pendingRealtimeListRefresh.current = true;
        refreshFirstPage(targetOrganizationId, false, true);
      }
    }, REALTIME_REFRESH_DEBOUNCE_MS);
  }

  function refreshFirstPage(targetOrganizationId: string, afterMarkAll = false, satisfiesRealtimeRefresh = false) {
    const requestGeneration = ++listGeneration.current;
    const requestOrganizationGeneration = organizationGeneration.current;
    setState((current) => current.organizationId === targetOrganizationId
      ? { ...current, listLoading: true, moreLoading: false, listError: null, mutationError: null }
      : current);
    void notificationsApi.list(targetOrganizationId, 0, PAGE_SIZE).then((page) => {
      if (mounted.current && currentOrganizationId.current === targetOrganizationId
        && organizationGeneration.current === requestOrganizationGeneration
        && listGeneration.current === requestGeneration
        && openOrganizationRef.current === targetOrganizationId) {
        setState((current) => current.organizationId === targetOrganizationId
          ? { ...current, items: page.items, page: page.page, hasNext: page.hasNext, listLoading: false, moreLoading: false }
          : current);
        if (satisfiesRealtimeRefresh) pendingRealtimeListRefresh.current = false;
      }
    }).catch((cause: unknown) => {
      if (mounted.current && currentOrganizationId.current === targetOrganizationId
        && organizationGeneration.current === requestOrganizationGeneration
        && listGeneration.current === requestGeneration
        && openOrganizationRef.current === targetOrganizationId) {
        setState((current) => current.organizationId === targetOrganizationId
          ? {
              ...current,
              listLoading: false,
              moreLoading: false,
              listError: afterMarkAll
                ? `Notifications were marked as read, but could not be refreshed. ${getErrorMessage(cause)}`
                : getErrorMessage(cause),
            }
          : current);
        if (satisfiesRealtimeRefresh) pendingRealtimeListRefresh.current = false;
      }
    });
    return requestGeneration;
  }

  async function refreshUnreadCount(targetOrganizationId: string) {
    const requestGeneration = ++countGeneration.current;
    const requestOrganizationGeneration = organizationGeneration.current;
    setState((current) => current.organizationId === targetOrganizationId
      ? { ...current, countLoading: true, countError: null }
      : current);
    try {
      const { unreadCount } = await notificationsApi.unreadCount(targetOrganizationId);
      if (mounted.current && currentOrganizationId.current === targetOrganizationId
        && organizationGeneration.current === requestOrganizationGeneration
        && countGeneration.current === requestGeneration) {
        setState((current) => current.organizationId === targetOrganizationId
          ? { ...current, unreadCount, countLoading: false, countError: null }
          : current);
      }
    } catch (cause) {
      if (mounted.current && currentOrganizationId.current === targetOrganizationId
        && organizationGeneration.current === requestOrganizationGeneration
        && countGeneration.current === requestGeneration) {
        setState((current) => current.organizationId === targetOrganizationId
          ? { ...current, unreadCount: null, countLoading: false, countError: getErrorMessage(cause) }
          : current);
      }
    }
  }

  async function loadMore() {
    if (!organizationId || visibleState.moreLoading || !visibleState.hasNext
      || openOrganizationRef.current !== organizationId) return;
    const targetOrganizationId = organizationId;
    const nextPage = visibleState.page + 1;
    const requestGeneration = listGeneration.current;
    const requestOrganizationGeneration = organizationGeneration.current;
    setState((current) => current.organizationId === targetOrganizationId
      ? { ...current, moreLoading: true, listError: null }
      : current);
    try {
      const result = await notificationsApi.list(targetOrganizationId, nextPage, PAGE_SIZE);
      if (mounted.current && currentOrganizationId.current === targetOrganizationId
        && organizationGeneration.current === requestOrganizationGeneration
        && listGeneration.current === requestGeneration
        && openOrganizationRef.current === targetOrganizationId) {
        setState((current) => current.organizationId === targetOrganizationId
          ? {
              ...current,
              items: appendUnique(current.items, result.items),
              page: result.page,
              hasNext: result.hasNext,
              moreLoading: false,
            }
          : current);
      }
    } catch (cause) {
      if (mounted.current && currentOrganizationId.current === targetOrganizationId
        && organizationGeneration.current === requestOrganizationGeneration
        && listGeneration.current === requestGeneration
        && openOrganizationRef.current === targetOrganizationId) {
        setState((current) => current.organizationId === targetOrganizationId
          ? { ...current, moreLoading: false, listError: getErrorMessage(cause) }
          : current);
      }
    }
  }

  async function markRead(notificationId: string) {
    if (!organizationId) return;
    const targetOrganizationId = organizationId;
    const requestOrganizationGeneration = organizationGeneration.current;
    const requestMarkAllGeneration = successfulMarkAllGeneration.current;
    setState((current) => current.organizationId === targetOrganizationId
      ? { ...current, mutationError: null, mutatingIds: new Set(current.mutatingIds).add(notificationId) }
      : current);
    try {
      const updated = await notificationsApi.markRead(targetOrganizationId, notificationId);
      if (mounted.current && currentOrganizationId.current === targetOrganizationId
        && organizationGeneration.current === requestOrganizationGeneration) {
        const mutationStillAppliesToList = successfulMarkAllGeneration.current === requestMarkAllGeneration;
        if (mutationStillAppliesToList) {
          // Invalidate list requests that could contain this notification's
          // earlier unread state before applying the mutation response.
          listGeneration.current += 1;
          setState((current) => current.organizationId === targetOrganizationId
            ? {
                ...current,
                items: current.items.map((item) => item.id === updated.id ? updated : item),
                listLoading: false,
                moreLoading: false,
                mutatingIds: withoutId(current.mutatingIds, notificationId),
              }
            : current);
          if (pendingRealtimeListRefresh.current && openOrganizationRef.current === targetOrganizationId) {
            // A successful read invalidated any realtime list request that
            // started before it. Re-run the pending refresh after the write.
            scheduleRealtimeRefresh(targetOrganizationId, false);
          }
        } else {
          // A successful mark-all owns the newer list refresh. This older
          // mutation may settle, but cannot cancel or overwrite that refresh.
          setState((current) => current.organizationId === targetOrganizationId
            ? { ...current, mutatingIds: withoutId(current.mutatingIds, notificationId) }
            : current);
        }
        void refreshUnreadCount(targetOrganizationId);
      }
    } catch (cause) {
      if (mounted.current && currentOrganizationId.current === targetOrganizationId
        && organizationGeneration.current === requestOrganizationGeneration) {
        setState((current) => current.organizationId === targetOrganizationId
          ? {
              ...current,
              mutationError: successfulMarkAllGeneration.current === requestMarkAllGeneration
                ? getErrorMessage(cause)
                : current.mutationError,
              mutatingIds: withoutId(current.mutatingIds, notificationId),
            }
          : current);
      }
    }
  }

  async function markAllRead() {
    if (!organizationId || visibleState.markingAll || visibleState.unreadCount === 0) return;
    const targetOrganizationId = organizationId;
    const requestOrganizationGeneration = organizationGeneration.current;
    setState((current) => current.organizationId === targetOrganizationId
      ? { ...current, markingAll: true, mutationError: null }
      : current);
    try {
      await notificationsApi.markAllRead(targetOrganizationId);
    } catch (cause) {
      if (mounted.current && currentOrganizationId.current === targetOrganizationId
        && organizationGeneration.current === requestOrganizationGeneration) {
        setState((current) => current.organizationId === targetOrganizationId
          ? { ...current, markingAll: false, mutationError: getErrorMessage(cause) }
          : current);
      }
      return;
    }

    if (!mounted.current || currentOrganizationId.current !== targetOrganizationId
      || organizationGeneration.current !== requestOrganizationGeneration) return;
    successfulMarkAllGeneration.current += 1;
    listGeneration.current += 1;
    setState((current) => current.organizationId === targetOrganizationId
      ? { ...current, items: [], unreadCount: null, listLoading: false, moreLoading: false, countLoading: true, mutatingIds: new Set(), markingAll: false }
      : current);
    void refreshUnreadCount(targetOrganizationId);
    if (openOrganizationRef.current !== targetOrganizationId) {
      pendingRealtimeListRefresh.current = false;
      return;
    }
    refreshFirstPage(targetOrganizationId, true, pendingRealtimeListRefresh.current);
  }

  function closeAndRestoreFocus() {
    closePanel(true);
  }

  const unreadCount = visibleState.unreadCount;
  const canMarkAll = (unreadCount ?? 0) > 0 && !visibleState.markingAll;

  return (
    <div className="relative">
      <button
        ref={triggerRef}
        type="button"
        disabled={!organizationId}
        aria-label={visibleState.countError ? "Notifications, unread count unavailable" : unreadCount === null ? "Notifications" : `Notifications, ${unreadCount} unread`}
        aria-haspopup="dialog"
        aria-expanded={open && openOrganizationId === organizationId}
        aria-controls="notification-center-panel"
        onClick={() => {
          if (open && openOrganizationId === organizationId) {
            closeAndRestoreFocus();
          } else if (organizationId) {
            openOrganizationRef.current = organizationId;
            setOpenOrganizationId(organizationId);
            setOpen(true);
          }
        }}
        className="relative inline-flex h-10 w-10 items-center justify-center rounded-lg border border-slate-700 bg-slate-900 text-slate-300 transition hover:border-violet-500/60 hover:bg-slate-800 hover:text-white disabled:cursor-not-allowed disabled:opacity-50"
      >
        <Bell className="h-4 w-4" aria-hidden="true" />
        <span className="sr-only">Open notifications</span>
        {organizationId && <span className="absolute -right-2 -top-2 min-w-5 rounded-full border border-slate-950 bg-violet-500 px-1.5 py-0.5 text-center text-[10px] font-bold leading-4 text-white">
          {visibleState.countError ? "!" : visibleState.countLoading && unreadCount === null ? "…" : unreadCount !== null && unreadCount > 99 ? "99+" : unreadCount ?? 0}
        </span>}
      </button>

      {open && organizationId && openOrganizationId === organizationId && <div
        id="notification-center-panel"
        ref={panelRef}
        role="dialog"
        aria-modal="false"
        aria-labelledby="notification-center-title"
        className="absolute right-0 top-12 z-50 flex max-h-[min(78vh,38rem)] w-[min(24rem,calc(100vw-2rem))] flex-col overflow-hidden rounded-2xl border border-slate-700 bg-slate-900 shadow-2xl shadow-black/50"
      >
        <header className="flex items-center justify-between border-b border-slate-800 px-4 py-3">
          <div><h2 id="notification-center-title" className="font-semibold text-white">Notifications</h2><p className="mt-0.5 text-xs text-slate-500">Organization activity</p></div>
          <div className="flex items-center gap-1">
            <button type="button" disabled={!canMarkAll} onClick={() => void markAllRead()} aria-label="Mark all notifications as read" className="rounded-lg p-2 text-slate-400 hover:bg-slate-800 hover:text-violet-200 disabled:cursor-not-allowed disabled:opacity-40"><CheckCheck className="h-4 w-4" /></button>
            <button type="button" onClick={closeAndRestoreFocus} aria-label="Close notifications" className="rounded-lg p-2 text-slate-400 hover:bg-slate-800 hover:text-white"><X className="h-4 w-4" /></button>
          </div>
        </header>

        {canMarkAll && <div className="border-b border-slate-800 px-4 py-2 text-right">
          <button type="button" disabled={visibleState.markingAll} onClick={() => void markAllRead()} className="text-xs font-medium text-violet-300 hover:text-violet-200 disabled:opacity-50">{visibleState.markingAll ? "Updating…" : "Mark all as read"}</button>
        </div>}

        {(visibleState.countError || visibleState.mutationError) && <p role="alert" className="mx-4 mt-3 rounded-lg border border-rose-900/60 bg-rose-950/40 px-3 py-2 text-xs text-rose-200">{visibleState.mutationError ?? visibleState.countError}</p>}
        <div className="min-h-0 overflow-y-auto" aria-live="polite">
          {visibleState.listLoading && visibleState.items.length === 0 && <p role="status" className="flex items-center justify-center gap-2 px-5 py-10 text-sm text-slate-400"><LoaderCircle className="h-4 w-4 animate-spin" />Loading notifications…</p>}
          {visibleState.listError && visibleState.items.length === 0 && <div className="px-5 py-8 text-center"><p role="alert" className="text-sm text-rose-200">{visibleState.listError}</p><button type="button" onClick={() => { closePanel(); requestAnimationFrame(() => { if (mounted.current && currentOrganizationId.current === organizationId) { openOrganizationRef.current = organizationId; setOpenOrganizationId(organizationId); setOpen(true); } }); }} className="mt-3 text-xs font-medium text-violet-300 hover:text-violet-200">Try again</button></div>}
          {!visibleState.listLoading && !visibleState.listError && visibleState.items.length === 0 && <div className="px-5 py-10 text-center"><Bell className="mx-auto h-6 w-6 text-slate-600" /><p className="mt-3 text-sm font-medium text-slate-300">You’re all caught up</p><p className="mt-1 text-xs text-slate-500">New task notifications will appear here.</p></div>}
          {visibleState.items.length > 0 && <ul className="divide-y divide-slate-800/80">
            {visibleState.items.map((notification) => <NotificationRow
              key={notification.id}
              notification={notification}
              saving={visibleState.mutatingIds.has(notification.id)}
              onMarkRead={() => void markRead(notification.id)}
            />)}
          </ul>}
          {visibleState.listError && visibleState.items.length > 0 && <p role="alert" className="px-4 py-2 text-xs text-rose-200">{visibleState.listError}</p>}
        </div>

        {visibleState.hasNext && <footer className="border-t border-slate-800 p-3">
          <button type="button" disabled={visibleState.moreLoading} onClick={() => void loadMore()} className="flex w-full items-center justify-center gap-2 rounded-lg border border-slate-700 px-3 py-2 text-xs font-medium text-slate-300 transition hover:bg-slate-800 disabled:opacity-50">
            {visibleState.moreLoading ? <LoaderCircle className="h-3.5 w-3.5 animate-spin" /> : <ChevronDown className="h-3.5 w-3.5" />}
            {visibleState.moreLoading ? "Loading more…" : "Load more"}
          </button>
        </footer>}
      </div>}
    </div>
  );
}

function NotificationRow({ notification, saving, onMarkRead }: {
  notification: Notification;
  saving: boolean;
  onMarkRead(): void;
}) {
  const unread = notification.readAt === null;
  const message = notificationMessage(notification.notificationType);

  return <li className={`relative px-4 py-3 transition ${unread ? "bg-violet-500/[0.07]" : "bg-transparent"}`}>
    {unread && <span className="absolute bottom-0 left-0 top-0 w-0.5 bg-violet-400" aria-hidden="true" />}
    <div className="flex items-start gap-3">
      <span className={`mt-1.5 h-2 w-2 shrink-0 rounded-full ${unread ? "bg-violet-400" : "bg-slate-700"}`} aria-label={unread ? "Unread" : "Read"} />
      <div className="min-w-0 flex-1 text-left">
        <span className="block text-sm font-medium text-slate-200">{message}</span>
        <span className="sr-only">{unread ? "Unread" : "Read"}</span>
        <span className="mt-1 block truncate text-xs text-slate-500">Task ID: {notification.taskId}</span>
        <time dateTime={notification.createdAt} className="mt-1.5 block text-[11px] text-slate-500">{formatTimestamp(notification.createdAt)}</time>
      </div>
      {unread && <button data-notification-row type="button" disabled={saving} onClick={onMarkRead} aria-label="Mark notification as read" title="Mark as read" className="rounded-md p-1.5 text-slate-500 hover:bg-slate-800 hover:text-violet-200 disabled:opacity-40"><Check className="h-4 w-4" /></button>}
    </div>
  </li>;
}

function notificationMessage(type: Notification["notificationType"]) {
  switch (type) {
    case "TASK_ASSIGNED":
      return "A task was assigned to you";
    case "TASK_REASSIGNED":
      return "A task was reassigned to you";
    default:
      return "You have a new notification";
  }
}

function appendUnique(current: Notification[], incoming: Notification[]) {
  const seen = new Set(current.map((notification) => notification.id));
  return [...current, ...incoming.filter((notification) => {
    if (seen.has(notification.id)) return false;
    seen.add(notification.id);
    return true;
  })];
}

function withoutId(current: Set<string>, id: string) {
  const next = new Set(current);
  next.delete(id);
  return next;
}

function formatTimestamp(value: string) {
  const date = new Date(value);
  return Number.isNaN(date.getTime())
    ? value
    : new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" }).format(date);
}

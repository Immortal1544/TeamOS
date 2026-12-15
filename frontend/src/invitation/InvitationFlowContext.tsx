
import {
  createContext,
  useCallback,
  useContext,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { useLocation, useNavigate } from "react-router-dom";

interface InvitationFlowContextValue {
  pendingInvitationToken: string | null;
  captureInvitationToken(token: string): void;
  clearPendingInvitation(): void;
}

const InvitationFlowContext =
  createContext<InvitationFlowContextValue | null>(null);

const INVITATION_ACCEPT_PATH = "/invitations/accept";

function isInvitationFlowPath(pathname: string | null) {
  return (
    pathname === INVITATION_ACCEPT_PATH ||
    pathname === "/invitations/register" ||
    pathname === "/login"
  );
}

export function InvitationFlowProvider({
  children,
}: {
  children: ReactNode;
}) {
  const [pendingInvitationToken, setPendingInvitationToken] =
    useState<string | null>(null);

  const captureInvitationToken = useCallback((token: string) => {
    setPendingInvitationToken(token);
  }, []);

  const clearPendingInvitation = useCallback(() => {
    setPendingInvitationToken(null);
  }, []);

  const value = useMemo(
    () => ({
      pendingInvitationToken,
      captureInvitationToken,
      clearPendingInvitation,
    }),
    [
      pendingInvitationToken,
      captureInvitationToken,
      clearPendingInvitation,
    ]
  );

  return (
    <InvitationFlowContext.Provider value={value}>
      {children}
    </InvitationFlowContext.Provider>
  );
}

export function useInvitationFlow() {
  const context = useContext(InvitationFlowContext);

  if (!context) {
    throw new Error(
      "useInvitationFlow must be used within InvitationFlowProvider"
    );
  }

  return context;
}

function isStructurallyValidToken(token: string) {
  return (
    token.length > 0 &&
    token === token.trim() &&
    !/[\u0000-\u001f\u007f]/.test(token)
  );
}

function locationIdentity(
  key: string,
  pathname: string,
  search: string,
  hash: string
) {
  return `${key}\u0000${pathname}\u0000${search}\u0000${hash}`;
}

function urlIdentity(pathname: string, search: string, hash: string) {
  return `${pathname}\u0000${search}\u0000${hash}`;
}

export function InvitationTokenCapture() {
  const location = useLocation();
  const navigate = useNavigate();

  const { captureInvitationToken, clearPendingInvitation } =
    useInvitationFlow();

  const processedLocationRef = useRef<string | null>(null);
  const scrubbedLocationRef = useRef<string | null>(null);
  const previousPathRef = useRef<string | null>(null);

  useLayoutEffect(() => {
    const identity = locationIdentity(
      location.key,
      location.pathname,
      location.search,
      location.hash
    );

    if (processedLocationRef.current === identity) {
      return;
    }

    processedLocationRef.current = identity;

    const currentUrl = urlIdentity(
      location.pathname,
      location.search,
      location.hash
    );

    if (scrubbedLocationRef.current === currentUrl) {
      scrubbedLocationRef.current = null;
      previousPathRef.current = location.pathname;
      return;
    }

    if (location.pathname !== INVITATION_ACCEPT_PATH) {
      if (!isInvitationFlowPath(location.pathname)) {
        clearPendingInvitation();
      }

      previousPathRef.current = location.pathname;
      return;
    }

    // Support legacy query-string links during migration.
    const searchParams = new URLSearchParams(location.search);
    const queryTokenValues = searchParams.getAll("token");

    // New invitation links carry the token in the URL fragment.
    const fragment = location.hash.startsWith("#")
      ? location.hash.slice(1)
      : location.hash;

    const hashParams = new URLSearchParams(fragment);
    const fragmentTokenValues = hashParams.getAll("token");

    const tokenValues = [
      ...queryTokenValues,
      ...fragmentTokenValues,
    ];

    const hasToken =
      queryTokenValues.length > 0 ||
      fragmentTokenValues.length > 0;

    if (hasToken) {
      if (
        tokenValues.length === 1 &&
        isStructurallyValidToken(tokenValues[0])
      ) {
        captureInvitationToken(tokenValues[0]);
      } else {
        clearPendingInvitation();
      }

      // Remove the token from both locations, including malformed
      // or duplicate values, before continuing the invitation flow.
      searchParams.delete("token");
      hashParams.delete("token");

      const remainingSearch = searchParams.toString();
      const remainingHash = hashParams.toString();

      const cleanLocation = {
        pathname: location.pathname,
        search: remainingSearch ? `?${remainingSearch}` : "",
        hash: fragmentTokenValues.length > 0
          ? remainingHash
            ? `#${remainingHash}`
            : ""
          : location.hash,
      };

      scrubbedLocationRef.current = urlIdentity(
        cleanLocation.pathname,
        cleanLocation.search,
        cleanLocation.hash
      );

      navigate(cleanLocation, { replace: true });
    } else if (!isInvitationFlowPath(previousPathRef.current)) {
      clearPendingInvitation();
    }

    previousPathRef.current = location.pathname;
  }, [
    captureInvitationToken,
    clearPendingInvitation,
    location.hash,
    location.key,
    location.pathname,
    location.search,
    navigate,
  ]);

  return null;
}

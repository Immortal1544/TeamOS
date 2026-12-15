import { useEffect, useId, useRef, useState } from "react";
import { organizationMembersApi, type OrganizationMember } from "../../api/organizationMembers";

interface MemberState {
  organizationId: string;
  members: OrganizationMember[];
  status: "loading" | "loaded" | "error";
  error: string | null;
}

export function AssigneeInput({ organizationId, value, onChange, disabled = false }: {
  organizationId: string;
  value: string;
  onChange(value: string): void;
  disabled?: boolean;
}) {
  const [memberState, setMemberState] = useState<MemberState | null>(null);
  const [retry, setRetry] = useState(0);
  const inputId = useId();
  const statusId = `${inputId}-status`;
  const previousOrganizationId = useRef<string | null>(null);
  const currentState = memberState?.organizationId === organizationId
    ? memberState
    : { organizationId, members: [], status: "loading" as const, error: null };

  useEffect(() => {
    let active = true;
    if (previousOrganizationId.current && previousOrganizationId.current !== organizationId) onChange("");
    previousOrganizationId.current = organizationId;
    setMemberState({ organizationId, members: [], status: "loading", error: null });

    void organizationMembersApi.list(organizationId).then((members) => {
      if (active) setMemberState({
        organizationId,
        members: members.filter((member) => member.status === "ACTIVE"),
        status: "loaded",
        error: null,
      });
    }).catch(() => {
      if (active) setMemberState({
        organizationId,
        members: [],
        status: "error",
        error: "Organization members could not be loaded.",
      });
    });

    return () => { active = false; };
  }, [organizationId, retry, onChange]);

  const selectedMemberAvailable = currentState.members.some((member) => member.userId === value);

  return (
    <div>
      <label htmlFor={inputId} className="block text-sm font-medium text-slate-300">Assignee</label>
      <select
        id={inputId}
        value={value}
        disabled={disabled || currentState.status !== "loaded"}
        onChange={(event) => onChange(event.target.value)}
        aria-describedby={statusId}
        className="mt-2 w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2.5 text-sm text-white outline-none focus:border-violet-500 disabled:cursor-not-allowed disabled:opacity-50"
      >
        <option value="">Unassigned</option>
        {value && !selectedMemberAvailable && <option value={value} disabled>Current assignee unavailable</option>}
        {currentState.members.map((member) => (
          <option key={member.membershipId} value={member.userId}>
            {member.email} · {member.role}
          </option>
        ))}
      </select>
      <div id={statusId} className="mt-1 flex items-center justify-between text-xs text-slate-500" aria-live="polite">
        {currentState.status === "loading" && <span role="status">Loading organization members…</span>}
        {currentState.status === "loaded" && currentState.members.length === 0 && <span>No active organization members available.</span>}
        {currentState.status === "error" && <span role="alert" className="text-rose-300">{currentState.error}</span>}
        {currentState.status === "error" && <button type="button" disabled={disabled} onClick={() => setRetry((count) => count + 1)} className="font-medium text-violet-300 hover:text-violet-200 focus-visible:outline focus-visible:outline-2 focus-visible:outline-violet-400 disabled:cursor-not-allowed disabled:opacity-50">Retry</button>}
      </div>
    </div>
  );
}

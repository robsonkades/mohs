import type { ExecutionSummaryResponse } from "../types/api.ts";

import { elapsedMilliseconds } from "./instant.ts";

export function attemptDuration(start: string | null | undefined, finish: string | null | undefined): number | null {
  if (!start || !finish) return null;
  const duration = elapsedMilliseconds(start, finish);
  return Number.isFinite(duration) && duration >= 0 ? duration : null;
}

export function durationLabel(milliseconds: number | null): string {
  if (milliseconds === null) return "—";
  if (milliseconds < 1000) return `${milliseconds.toLocaleString("pt-BR", { maximumFractionDigits: 3 })} ms`;
  if (milliseconds < 60_000) return `${(milliseconds / 1000).toLocaleString("pt-BR", { maximumFractionDigits: 2 })} s`;
  return `${Math.floor(milliseconds / 60_000)} min ${Math.floor(milliseconds % 60_000 / 1000)} s`;
}

/** A previous start/result never supplies the timing or runner of a newly queued attempt. */
export function executionAttempt(execution: ExecutionSummaryResponse) {
  const context = execution.context;
  const number = context?.activeAttemptNumber ?? context?.lastFinishedAttempt?.number ?? null;
  const start = context?.attemptStartRecorded && execution.lastStartedAttempt?.number === number
    ? execution.lastStartedAttempt : null;
  const finish = context?.activeAttemptNumber == null && context?.lastFinishedAttempt?.number === number
    ? context.lastFinishedAttempt : null;
  return {
    number,
    startedAt: start?.startedAt ?? null,
    finishedAt: finish?.finishedAt ?? null,
    outcome: finish?.outcome ?? null,
    runner: start ? context?.startedRunner ?? null : null,
    nodeId: start ? context?.startedNodeId ?? null : null,
    duration: attemptDuration(start?.startedAt, finish?.finishedAt),
  };
}

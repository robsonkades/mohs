import type { EngineState, ExecutionState, Priority } from "../types/api";
import { Badge } from "@/components/ui/badge";
import { cn } from "@/lib/utils";
import { Activity, Ban, CheckCircle2, CircleAlert, Clock3, Pause, RotateCcw, type LucideIcon } from "lucide-react";
import { messages } from "../lib/locale";

export type Tone = "good" | "warning" | "serious" | "critical" | "info" | "neutral" | "cancelled";

const TONE_CLASSES: Record<Tone, string> = {
  good: "bg-good/10 text-good border-good/20",
  warning: "bg-warning/10 text-warning border-warning/20",
  serious: "bg-serious/10 text-serious border-serious/20",
  critical: "bg-critical/10 text-critical border-critical/20",
  info: "bg-info/10 text-info border-info/20",
  neutral: "bg-neutral/10 text-neutral border-neutral/20",
  cancelled: "bg-cancelled/10 text-cancelled border-cancelled/20",
};

/**
 * A semantic dot and readable state label on a quiet tinted background. The label itself
 * distinguishes states, so color never carries identity alone.
 */
export function StatusBadge({ tone, label, live = false, icon: Icon }: { tone: Tone; label: string; live?: boolean; icon?: LucideIcon }) {
  return (
    <Badge variant="outline" className={cn("status-badge h-auto max-w-full whitespace-normal rounded px-2 py-0.5 text-left font-sans text-[11px] font-medium leading-4", TONE_CLASSES[tone])}>
      {Icon ? <Icon className="size-3 shrink-0" aria-hidden="true" /> : <span className={"size-1.5 shrink-0 rounded-full bg-current" + (live ? " live-dot" : "")} />}
      <span className="min-w-0">{label}</span>
    </Badge>
  );
}

export const TONE_COLOR_VAR: Record<Tone, string> = {
  good: "var(--status-good)",
  warning: "var(--status-warning)",
  serious: "var(--status-serious)",
  critical: "var(--status-critical)",
  info: "var(--status-info)",
  neutral: "var(--status-neutral)",
  cancelled: "var(--status-cancelled)",
};

/**
 * A job has no state enum here: it has `paused`, and the schedule says the rest. A boolean badge
 * is what the data supports — an Active/Paused/Cancelled lifecycle would promise transitions the
 * API does not have, since cancelling acts on an execution, never on a job.
 */
export function JobPausedBadge({ paused }: { paused: boolean }) {
  return paused ? <StatusBadge tone="warning" label={messages.paused} icon={Pause} /> : <StatusBadge tone="good" label={messages.active} icon={Activity} />;
}

export const EXECUTION_STATE_TONE: Record<ExecutionState, Tone> = {
  ENQUEUED: "neutral",
  RUNNING: "info",
  RETRY_WAITING: "warning",
  SUCCEEDED: "good",
  FAILED: "critical",
  CANCELLED: "cancelled",
};

/** RETRY_WAITING has an underscore; titleCase alone would render "Retry_scheduled". */
export const EXECUTION_STATE_LABEL: Record<ExecutionState, string> = messages.executionState;

const EXECUTION_STATE_ICON: Record<ExecutionState, LucideIcon> = {
  ENQUEUED: Clock3,
  RUNNING: Activity,
  RETRY_WAITING: RotateCcw,
  SUCCEEDED: CheckCircle2,
  FAILED: CircleAlert,
  CANCELLED: Ban,
};

export function ExecutionStateBadge({ state }: { state: ExecutionState }) {
  return (
    <StatusBadge
      tone={EXECUTION_STATE_TONE[state]}
      label={EXECUTION_STATE_LABEL[state]}
      live={state === "RUNNING"}
      icon={EXECUTION_STATE_ICON[state]}
    />
  );
}

export const ENGINE_STATE_TONE: Record<EngineState, Tone> = {
  CREATED: "neutral",
  STARTING: "neutral",
  RUNNING: "good",
  PAUSED: "warning",
  DRAINING: "serious",
  STOPPED: "cancelled",
  FAILED: "critical",
};

export function EngineStateBadge({ state }: { state: EngineState }) {
  return <StatusBadge tone={ENGINE_STATE_TONE[state]} label={messages.engineState[state]} live={state === "RUNNING"} />;
}

const PRIORITY_OPACITY: Record<Priority, string> = {
  CRITICAL: "opacity-100 font-semibold",
  HIGH: "opacity-100 font-medium",
  NORMAL: "opacity-100",
  LOW: "opacity-100",
  BACKGROUND: "opacity-100",
};

export function PriorityTag({ priority }: { priority: Priority }) {
  return (
    <span className={"font-mono text-[11px] uppercase tracking-wide text-muted-foreground " + PRIORITY_OPACITY[priority]}>
      {messages.priority[priority]}
    </span>
  );
}

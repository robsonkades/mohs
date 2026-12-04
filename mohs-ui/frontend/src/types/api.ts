// Mirrors the records returned by io.mohs.rest.*. Instant serializes as an ISO-8601 string and
// Duration as an ISO-8601 duration string ("PT1M", "PT15M") — Spring Boot's default Jackson
// JSR-310 config, and the shape mohs-rest's own contract tests assert.

/**
 * io.mohs.core.execution.ExecutionState — declaration order is lifecycle order, and exposed order
 * is contract, so the ARRAY is the source and the union is derived from it. A screen that offers
 * the states (the executions filter) iterates this instead of retyping the six literals, which is
 * how one of them goes missing when the server grows a seventh.
 */
export const EXECUTION_STATES = [
  "ENQUEUED",
  "RUNNING",
  "RETRY_WAITING",
  "SUCCEEDED",
  "FAILED",
  "CANCELLED",
] as const;

export type ExecutionState = (typeof EXECUTION_STATES)[number];

/** The three states /overview always carries: the live work. Terminal states have no all-time count. */
export const LIVE_STATES = ["ENQUEUED", "RUNNING", "RETRY_WAITING"] as const satisfies readonly ExecutionState[];

export type Priority = "CRITICAL" | "HIGH" | "NORMAL" | "LOW" | "BACKGROUND";

/** io.mohs.core.schedule.Misfire */
export type Misfire = "IGNORE" | "FIRE_NOW";

/** io.mohs.core.definition.DefinitionSource */
export type DefinitionSource = "ANNOTATION" | "PROGRAMMATIC";

export type ScheduleType = "CRON" | "INTERVAL" | "ON_DEMAND";

/**
 * io.mohs.rest.job.ScheduleView — sealed union discriminated by `type`, using the same
 * discriminant name Java's @JsonTypeInfo emits. It is also the request body of
 * PATCH /jobs/{jobKey}/schedule, not only a read shape.
 */
export type ScheduleView =
  | { type: "CRON"; expression: string; zone: string }
  | { type: "INTERVAL"; interval: string; afterFinish: boolean }
  | { type: "ON_DEMAND" };

/** io.mohs.rest.CursorPage — `items`/`nextCursor`; a null cursor means this was the last page. */
export interface CursorPage<T> {
  items: T[];
  nextCursor: string | null;
}

/** io.mohs.rest.job.JobResponse */
export interface JobResponse {
  /** Optional for compatibility with servers that predate business metadata. */
  description?: string | null;
  owner?: string | null;
  /** Latest recorded attempt admission, independent of ID creation order; absent on older servers. */
  lastExecution?: { executionId: string; attemptNumber: number; startedAt: string } | null;
  jobKey: string;
  name: string;
  executableKey: string;
  schedule: ScheduleView;
  runner: string | null;
  window: string | null;
  rateLimit: string | null;
  misfire: Misfire;
  retries: number;
  timeout: string | null;
  retryPolicy: string | null;
  source: DefinitionSource;
  paused: boolean;
  nextFireAt: string | null;
}

/** io.mohs.rest.execution.ExecutionSummaryResponse — what the paged search returns (no latest-attempt diagnostics). */
export interface ExecutionSummaryResponse {
  executionId: string;
  jobKey: string;
  state: ExecutionState;
  scheduledAt: string;
  firedAt: string | null;
  /** Latest admitted attempt; may belong to the preceding attempt while a retry waits. */
  lastStartedAttempt?: { number: number; startedAt: string } | null;
  /** Absent on older servers; historical values must not be inferred from current job settings. */
  context?: ExecutionContext | null;
  actor: string;
}

export interface ExecutionContext {
  jobName: string | null;
  activeAttemptNumber: number | null;
  nextAttemptAt: string | null;
  finishedAt: string | null;
  lastFinishedAttempt: { number: number; finishedAt: string; outcome: ExecutionState } | null;
  attemptStartRecorded: boolean;
  startedRunner: string | null;
  startedNodeId: string | null;
}

/** io.mohs.rest.execution.AttemptResponse */
export interface AttemptResponse {
  number: number;
  startedAt: string;
  finishedAt: string | null;
  outcome: ExecutionState;
  error: string | null;
}

/** io.mohs.rest.execution.ExecutionResponse — the detail view, with the latest completed attempt. */
export interface ExecutionResponse extends ExecutionSummaryResponse {
  lastAttempt: AttemptResponse | null;
}

/** io.mohs.rest.overview.ThroughputView */
export interface ThroughputView {
  window: string;
  succeeded: number;
  failed: number;
  /**
   * Terminal executions per second over `window`, divided server-side. The division is
   * trivial; parsing the ISO-8601 duration to do it here is not, and a client that gets it wrong
   * draws a wrong chart with no symptom. `window` stays in the payload so this can be checked.
   */
  ratePerSecond: number;
}

/** io.mohs.rest.overview.OverviewResponse */
export interface OverviewResponse {
  executionCountsByStatus: Partial<Record<ExecutionState, number>>;
  throughput: ThroughputView;
  /**
   * A short fixed window (PT10S) that exists to become a rate, not to be read as a count
   * It is NOT a slice of `throughput`: the long window is caller-chosen and may be
   * shorter than 10s, and the two counts are separate round trips — so subtracting or stacking one
   * from the other goes negative sooner or later.
   *
   * <p>Without it the dashboard has only instantaneous gauges, and by Little`s Law those sit at
   * zero for any fast job: measured, 4 of 60 samples showed live work while 39 executions
   * completed per minute.
   */
  recent: ThroughputView;
}

/** io.mohs.rest.ratelimit.RateLimitResponse */
export interface RateLimitResponse {
  description?: string | null;
  name: string;
  max: number;
  window: string;
  available: number;
}

/** io.mohs.core.EngineState */
export type EngineState = "CREATED" | "STARTING" | "RUNNING" | "PAUSED" | "DRAINING" | "STOPPED" | "FAILED";

/** io.mohs.rest.runner.RunnerResponse — node-local: describes the process that answered, not the cluster. */
export interface RunnerResponse {
  name: string;
  mode: "IO" | "CPU";
  max: number;
  running: number;
}

/** io.mohs.rest.node.NodeResponse */
export interface NodeResponse {
  nodeId: string;
  state: EngineState;
  lastHeartbeatAt: string;
}

/** io.mohs.rest.AcceptedExecutionResponse — the 202 body, for both schedule and retry. */
export interface AcceptedExecutionResponse {
  executionId: string;
  jobKey: string;
  scheduledAt: string;
  actor: string;
}

/**
 * io.mohs.rest.RuntimePatchResponse — the runtime-PATCH envelope. `notice` is never null: the
 * change holds until the next boot, and the UI surfaces that instead of pretending it is permanent.
 */
export interface RuntimePatchResponse<T> {
  resource: T;
  notice: string;
}

export interface ExecutionFilters {
  status?: ExecutionState;
  jobKey?: string;
  from?: string;
  to?: string;
}

export interface ExecutionBrowseFilters extends ExecutionFilters {
  q?: string;
  order?: "ASC" | "DESC";
}

export interface ExecutionSliceResponse extends CursorPage<ExecutionSummaryResponse> {
  total: number;
  countsByStatus: Record<ExecutionState, number>;
  asOf: string;
  checkedAt: string;
}

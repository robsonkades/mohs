# REST endpoints

Status: Active · Last Reviewed: 2026-12-06 · Source of Truth: Repository (`io.mohs.rest`)

All paths are relative to `mohs.api.base-path` (default `/api/mohs/v1`), which is itself relative to
the host's `server.servlet.context-path`.

**Authentication: none.** See [security](../08-security/security-overview.md).

## Endpoint index

| Method | Path | Purpose | Success |
| --- | --- | --- | --- |
| `GET` | `/overview` | The dashboard's polling anchor | 200 |
| `GET` | `/overview/activity` | Historical activity over 1h, 6h or 24h | 200 |
| `GET` | `/overview/stream` | The same snapshot pushed over SSE | 200 `text/event-stream` |
| `GET` | `/jobs` | Every registered job | 200 |
| `GET` | `/jobs/{jobKey}` | One job | 200 |
| `POST` | `/jobs/{jobKey}/schedule` | Invoke a job | **202** |
| `POST` | `/jobs/{jobKey}/pause` | Suspend automatic firing | 200 |
| `POST` | `/jobs/{jobKey}/resume` | Re-enable firing | 200 |
| `PATCH` | `/jobs/{jobKey}/schedule` | Change the schedule at runtime | 200 |
| `GET` | `/jobs/{jobKey}/executions` | That job's executions, paginated | 200 |
| `GET` | `/executions` | Global execution search, paginated | 200 |
| `GET` | `/executions/browse` | Cursor-based execution history used by the dashboard | 200 |
| `GET` | `/executions/{id}` | One execution, with its latest completed attempt | 200 |
| `POST` | `/executions/{id}/cancel` | Cooperative cancellation | **202** |
| `POST` | `/executions/{id}/retry` | Manual retry of a `FAILED` execution | **202** |
| `GET` | `/rate-limits` | Declared limits and bucket balances | 200 |
| `GET` | `/cluster/capacity` | Published dispatch occupancy and runners for every retained session | 200 |
| `GET` | `/runners/capacity` | Responding node, active slots and executor queues | 200 |
| `GET` | `/runners` | **This node's** runners and occupancy | 200 |
| `GET` | `/nodes` | The cluster's nodes | 200 |
| `GET` | `/batches/{id}` | Batch counters | 200 |

---

## Overview

### `GET /overview`

The dashboard's polling anchor: live-work counts plus terminal throughput.

| Parameter | In | Required | Default | Notes |
| --- | --- | --- | --- | --- |
| `window` | query | No | `60s` | A duration in either style (`15m` or `PT15M`). Clamped to `[1s, 1h]` — asking for more is not an error, and the **applied** window travels back in `throughput.window` |

```json
{
  "executionCountsByStatus": { "ENQUEUED": 12, "RUNNING": 3, "RETRY_WAITING": 0 },
  "throughput": { "window": "PT1M",  "succeeded": 940, "failed": 6, "ratePerSecond": 15.77 },
  "recent":     { "window": "PT10S", "succeeded": 158, "failed": 1, "ratePerSecond": 15.90 }
}
```

**Why two throughput readings.** The live counts are instantaneous gauges, and by Little's Law
(`L = λ × W`) they are about zero for any fast job: a 1 ms job fired once per second has an average
concurrency of 0.001, so sampling every 2 s finds it in one reading out of a thousand. Measured on
the dashboard: 4 samples with live work out of 60, peaking at 1, while 39 executions completed per
minute. Anyone receiving only `L` concludes the system is idle while it works.

`recent` is a **short, fixed 10 s window whose only purpose is to be divided** — `ratePerSecond`
yields the missing λ. It cannot be derived from `throughput`, which is a long sliding window:
differencing two consecutive readings gives *(what entered) − (what left through the other end)*,
which is zero in steady state.

**The two are NOT nested, and that is contract.** `recent` is not a slice of `throughput`. Two
independent reasons: the long window is caller-chosen and may be *shorter* than 10 s (`?window=1s`
is valid); and the counts are separate round trips in distinct snapshots — measured at about 19 rows
of asymmetry per call at a 4 k/s operating point. **Adding, subtracting or stacking one on the other
produces a negative number sooner or later.**

`executionCountsByStatus` always carries all three live states, zeros included — an absent key and a
zero are the same information, and a polling contract should not force the consumer to tell them
apart. Terminal states deliberately have **no all-time count**: history grows without bound, and this
endpoint is polled.

| Status | Condition |
| --- | --- |
| 200 | |
| 422 | `window` is not a parsable duration |

### `GET /overview/activity`

`GET /overview/activity?window=6h` under the configured API base returns
cluster-wide retained counts for 1h (default), 6h or 24h. Other durations
return 422. The existing overview snapshot and its stream keep their own
throughput window. The activity response contains `hours`, `asOf`,
`coveredSince`, `succeeded`, `failed` and 24 chronological `buckets`.
Each bucket contains `start` (inclusive), `end` (exclusive), `complete`,
`succeeded` and `failed`. The totals are sums of those same buckets.
Only the current SUCCEEDED/FAILED state and finish time of each retained
execution count. A rearmed retry disappears until its next terminal result.
For incomplete buckets the counts are lower bounds, including when zero.

### `GET /overview/stream`

Server-Sent Events. See [streaming](streaming.md).

---

## Jobs

### `GET /jobs`

Returns `JobResponse[]`. Bounded cardinality, no pagination.

```json
[{
  "jobKey": "nightly-invoices",
  "name": "nightly-invoices",
  "executableKey": "nightly-invoices",
  "schedule": { "type": "CRON", "expression": "0 0 3 * * *", "zone": "America/Sao_Paulo" },
  "runner": "io", "window": null, "rateLimit": null,
  "misfire": "IGNORE", "retries": 3, "timeout": "PT10M", "retryPolicy": null,
  "source": "ANNOTATION", "paused": false, "nextFireAt": "2026-08-30T06:00:00Z",
  "description": null, "owner": null, "lastExecution": null
}]
```

`description` (up to 2000 characters) and `owner` (up to 255) are nullable business metadata, included in list, detail, command responses and the jobs SSE projection. `owner` identifies the responsible person or team; it does not identify the worker or grant permissions. Older declarations return null. Clients should also tolerate absent fields when talking to an older server.

`name` falls back to the `jobKey` when no label was set. `nextFireAt` is `null` for an on-demand job
or a fixed-delay job awaiting completion. A paused job can retain its next firing
instant; use `paused` to determine whether automatic firing is suspended.

`schedule` is a **discriminated union** with an explicit `type` in the JSON, so it is portable across
client languages:

| `type` | Fields |
| --- | --- |
| `CRON` | `expression` (up to 255 characters), `zone` |
| `INTERVAL` | `interval` (ISO-8601), `afterFinish` (boolean) |
| `ON_DEMAND` | — |

### `GET /jobs/{jobKey}`

| Status | Condition |
| --- | --- |
| 200 | |
| 404 | Unknown job. `nearbyJobKeys` is included when the server finds suggestions |

### `POST /jobs/{jobKey}/schedule`

Invoke a job.

| Parameter | In | Required |
| --- | --- | --- |
| `Idempotency-Key` | header | Optional. When supplied, use 1–255 ASCII characters from `A–Z`, `a–z`, `0–9` and `._:/-`. A blank or invalid key returns 422 |
| `X-Mohs-Actor` | header | No — falls back to `anonymous` |

```json
{
  "payload": { "invoiceId": 4711 },
  "at": "2026-08-30T03:00:00Z",
  "priority": "HIGH"
}
```

| Field | Required | Notes |
| --- | --- | --- |
| `payload` | Yes (may be `{}`) | Converted to the handler's declared parameter type. A job that declares no payload rejects a non-empty one |
| `at` | No | Absolute time |
| `delay` | No | ISO-8601 duration from now, **computed on the server** and therefore immune to client clock skew |
| `priority` | No | `CRITICAL`, `HIGH`, `NORMAL` (default), `LOW`, `BACKGROUND` |

`at` and `delay` are **mutually exclusive**; both absent means now. A negative `delay` is rejected —
it would silently become `at(now − X)`, an execution immediately due with no warning.

**202 Accepted** with `Location: …/executions/{id}`:

```json
{ "executionId": "0198e...", "jobKey": "send-invoice",
  "scheduledAt": "2026-08-30T03:00:00Z", "actor": "ops@acme.com" }
```

| Status | Condition |
| --- | --- |
| 202 | Accepted, or **deduplicated** — a repeat with the same `Idempotency-Key` returns the original receipt |
| 400 | Invalid `X-Mohs-Actor` (too long, control/bidi characters, or `scheduler`) |
| 404 | Unknown job |
| 422 | `at` and `delay` together; negative `delay`; payload incompatible with the handler's parameter type, **an unknown property included** (a misspelt field is refused, never a silent `null`); a payload sent to a job that accepts none; an invalid `Idempotency-Key` |

### `POST /jobs/{jobKey}/pause` · `POST /jobs/{jobKey}/resume`

No body. Returns the updated `JobResponse` (200). Cluster-wide. **Manual scheduling still works while
paused.**

### `PATCH /jobs/{jobKey}/schedule`

Body is a `ScheduleView`:

```json
{ "type": "INTERVAL", "interval": "PT5M", "afterFinish": false }
```

Response is a `RuntimePatchResponse<JobResponse>`:

```json
{
  "resource": {},
  "notice": "Emergency change: it holds until the next boot; encode it in properties to make it permanent."
}
```

`resource` contains the complete updated `JobResponse` (omitted above for brevity).

The trigger is recomputed from the clock in the same write; `ON_DEMAND` disarms the recurrence. The
actor is resolved **before** the mutation, so a 4xx genuinely means "nothing changed" — and the
audit log records what *this* actor asked for (the body), not the post-write snapshot, so two
concurrent `PATCH`es never swap authorship.

| Status | Condition |
| --- | --- |
| 200 | |
| 400 | Invalid actor |
| 404 | Unknown or retired job |
| 422 | Invalid schedule, including a non-positive interval, a blank cron expression, an expression longer than 255 characters, or a cron that never fires |

### `GET /jobs/{jobKey}/executions`

| Parameter | In | Default |
| --- | --- | --- |
| `cursor` | query | none |
| `size` | query | 50, max 200 |

Returns `CursorPage<ExecutionSummaryResponse>`. 404 for an unknown job.

---

## Executions

### `GET /executions`

| Parameter | In | Notes |
| --- | --- | --- |
| `status` | query | `ENQUEUED`, `RUNNING`, `RETRY_WAITING`, `SUCCEEDED`, `FAILED`, `CANCELLED`. Applies to the **derived** state |
| `jobKey` | query | |
| `from`, `to` | query | ISO-8601 instants over `scheduled_at` in the half-open interval `[from, to)`. Both bounds round up to stored microsecond precision. An execution exactly at `to` belongs to the following interval. |
| `cursor` | query | Opaque; the previous page's last `executionId` |
| `size` | query | 50, max 200 |

```json
{
  "items": [{
    "executionId": "0198e...", "jobKey": "send-invoice", "state": "SUCCEEDED",
    "scheduledAt": "2026-08-29T14:00:00Z", "firedAt": null, "actor": "ops@acme.com"
  }],
  "nextCursor": "0198d..."
}
```

`firedAt` is the claim instant while `RUNNING`, and **`null` once the execution completes** —
ownership lives in the lease table, which is deleted at completion. The historical question "when
did the latest completed attempt start" belongs to `lastAttempt.startedAt` in the detail view.

The `status` filter targets different storage per value: a terminal value filters the column,
`RUNNING` filters ownership, and `ENQUEUED`/`RETRY_WAITING` filter the queue.

### `GET /executions/browse`

Global history exploration for the dashboard. The legacy `GET /executions` contract above is
unchanged. This endpoint returns bounded summaries plus exact counts of the searched cohort.

| Parameter | Notes |
| --- | --- |
| `q` | At most 200 UTF-16 characters. Literal substring of execution ID, job key, current job name and the runner of the matching recorded attempt. Unicode NFD, removal of combining marks, lower case; `%`, `_` and brackets have no wildcard meaning. An unknown historical runner does not match the current configured runner. |
| `status`, `jobKey` | Optional derived-state and exact job filters. |
| `from`, `to` | Inclusive lower / exclusive upper bounds on scheduled time: `[from, to)`. Both bounds round upward to the next stored microsecond, preserving their comparisons; `from` must precede `to` before rounding. |
| `order` | `DESC` (default) or `ASC`, over unique UUIDv7 identities, representing creation order. Does not sort by scheduled time or attempt start. |
| `size` | Default 8, from 1 to 100. |
| `cursor` | Opaque continuation, bound to the normalized filters and order; expires after 15 minutes. Omit to refresh. |

The response has `items`, `nextCursor`, `total`, `countsByStatus`, `asOf` and `checkedAt`.
`total` includes the selected status; the six `countsByStatus` values ignore only that status
selection, so the failure tab keeps the same text/job/time scope. Counts never derive from the
loaded page. No payload or error diagnostics are included in `items`.

The first read fixes the maximum observed identity and the clock used to distinguish ENQUEUED
from RETRY_WAITING. Continuations recheck a digest of identities/states in that cohort; text search
also includes the matching name/runner values. Newer identities stay outside the exploration.
Retention, backfilled identities, changes in membership/state or expiry produce **409**; clients
must preserve already displayed rows and explicitly refresh, not append another cohort or retry
automatically. Even a state swap that leaves all counts unchanged is detected. Changing filters
or order with the old cursor produces **422**. Each request still uses the host's normal read
authorization; a cursor is not a credential or a persisted snapshot.

`asOf` is the fixed visibility clock; `checkedAt` is the current request's check time. This is not
a temporal database query or a complete historical snapshot of all fields. Loaded row values
remain displayed until refresh; execution detail is a separate current-state read. A busy scope
may require refresh before another page can be loaded.

The JDBC implementation obtains counts, continuation and rows from one statement snapshot,
with a three-second read budget and at most `size` execution DTOs. Work and driver/database
buffers grow with the history inside the time/job bounds; this is not an indexed constant-cost
text search. SQL Server uses the already-required READ_COMMITTED_SNAPSHOT setting. No schema,
index or database setting is changed by this feature. Stores implementing only the legacy SPI
do not acquire browse support automatically. The [JDBC browse benchmark](../../mohs-benchmark/src/test/java/io/mohs/store/jdbc/ExecutionBrowsePerformanceScenario.java)
exercises this query across the supported databases.

### `GET /executions/{id}`

The same shape **plus nullable `lastAttempt`**:

```json
{
  "executionId": "0198e...", "jobKey": "send-invoice", "state": "FAILED",
  "scheduledAt": "...", "firedAt": null, "actor": "ops@acme.com",
  "lastAttempt": {
    "number": 2, "startedAt": "...", "finishedAt": "...", "outcome": "FAILED", "error": "connect timed out"
  }
}
```

`error` is non-null exactly when `outcome` is `FAILED`. Successful and cancelled
attempts have no error message. Before any completion, `lastAttempt` is null. A running/waiting retry
still shows its previous completed attempt. Earlier attempts are not retained. 404 for an unknown id.

### `POST /executions/{id}/cancel`

No body. **202 Accepted** with `Location: …/executions/{id}` and the execution's **current** state —
not necessarily terminal.

| Current state | Effect |
| --- | --- |
| `ENQUEUED` / `RETRY_WAITING` | Becomes `CANCELLED` immediately |
| `RUNNING` | The request is recorded. The owner signals the handler when its [cancellation scan](../03-functional/cancellation-and-timeouts.md) reaches the execution. The handler decides when to stop. |
| Terminal | No change; the response shows the state that stood |

Cancellation is never immediate and never guaranteed: a completion may win the race, and in that
case it stands.

The actor is resolved **before** the mutation, like on every mutation of this API, and logged with
the request at INFO — the execution keeps its original invoker, so the log line is the audit trail
of who asked.

| Status | Condition |
| --- | --- |
| 202 | |
| 400 | Invalid `X-Mohs-Actor` |
| 404 | Unknown id |
| 422 | Blank id |

### `POST /executions/{id}/retry`

No body. Rearms the **same** `FAILED` execution in the queue, due now, bypassing the retry
budget.

**202 Accepted** with `AcceptedExecutionResponse`. The `actor` is the *original* invocation's, since
nothing new is inserted.

Deliberately **no `Idempotency-Key`**: nothing new is inserted, so there is nothing to deduplicate.
The idempotence is the CAS itself — repeating the POST returns 409 naming the current state.

The actor is resolved **before** the mutation and logged at INFO with the request, as on `cancel`.

| Status | Condition |
| --- | --- |
| 202 | |
| 400 | Invalid `X-Mohs-Actor` |
| 404 | Unknown id |
| 409 | The execution is outside `FAILED`, belongs to a retired job or a batch, or originated from a scheduled occurrence |
| 422 | Blank id |

---

## Rate limits

### `GET /rate-limits`

Ordered by name — the list is read by people, and a stable order between calls is the minimum for
comparing two snapshots.

```json
[{ "name": "smtp", "max": 100, "window": "PT1M", "available": 37, "description": "Outbound mail" }]
```

`available` means **tokens available now**, not "used". The refill is applied in memory at read time,
so a bucket that has refilled shows as refilled; the read consumes no token and takes no lock.

Throughput limits are read-only through REST. To change the maximum or window, update the declaration and redeploy. The default registration policy applies it to the shared bucket. The optional `description` comes from the responding application's configuration.

---

## Runners

### `GET /cluster/capacity`

Returns an array in node ID order. Each item contains the session's `nodeId`, last published
`state`, heartbeat timestamp `asOf`, database-checked lease validity `live` and a nullable
`capacity`. A reading includes `inFlight`, `dispatchLimit` and per-runner observations
(`name`, `mode`, `active`, `queued`, `max` and optional `description`). Each worker
publishes on registration and lease renewal. The same query works on every instance.

An expired or revoked lease and a worker running an earlier version both yield an unavailable reading.
The dashboard sums in-flight counts and dispatch limits of reporting workers in the RUNNING state.
A missing reading for a worker last seen in RUNNING state makes that total partial.
An empty array means there are no retained sessions.

### `GET /runners/capacity`

The response contains `nodeId`, lifecycle `state`, UTC `asOf` and the runners in the responding process. Each runner reports its name, mode, maximum concurrency, executing tasks (`active`), waiting CPU tasks (`queued`) and optional description. Counters are sampled during the request. IO runners have no executor queue. The overview sums active slots and ceilings within this response. A load balancer may select a different node for the next request.

Hosts can supply descriptions through `mohs.runners.<name>.description` and `mohs.rate-limits.<name>.description` on their configuration declarations. Rate-limit reads return the configured description with the shared bucket balance.

### `GET /runners`

```json
[{ "name": "io", "mode": "IO", "max": 64, "running": 12 },
 { "name": "cpu", "mode": "CPU", "max": 8, "running": 11 }]
```

The response describes the process that served the request. Behind a load balancer, successive requests can reach different nodes. Use `GET /cluster/capacity` for the last published reading from each session.

| Field | Meaning |
| --- | --- |
| `max` | `maxConcurrent` for an IO runner, `maxSize` for a CPU runner |
| `running` | Accepted and not finished. In IO mode that is effectively what is executing; **in CPU mode it includes what waits in the queue, so it can exceed `max`** — which is exactly the backlog an operator needs to see. `max(0, running − max)` is a lower bound on waiting work, not an exact queue-depth reading |

Read-only: a runner is configuration, not adjustable runtime.

---

## Nodes

### `GET /nodes`

```json
[{ "nodeId": "0198e...", "state": "RUNNING", "lastHeartbeatAt": "2026-08-29T14:22:31Z" }]
```

Most recent heartbeat first, ties broken by `nodeId` — an order exposed through an API is contract,
never the table's physical order.

**Death is not a field.** A crash writes nothing; the reader derives alive-versus-suspect from the
age of `lastHeartbeatAt`. `STOPPED` is the only self-reported outcome, and the purge keeps the list
to recent nodes. `state` is one of `CREATED`, `STARTING`, `RUNNING`, `PAUSED`, `DRAINING`, `STOPPED`.
A node waiting in `STARTING` has no heartbeat row yet. A failed loop can leave a previous `RUNNING` or `DRAINING` observation in the database. `GET /cluster/capacity` includes the lease validity for each retained session.

Bounded cardinality — the cluster's size plus whatever residue the purge has not yet collected — so
no pagination.

---

## Batches

### `GET /batches/{id}`

```json
{ "batchId": "0198e...", "name": "nightly-invoices", "state": "RUNNING",
  "total": 100, "succeeded": 61, "failed": 2, "pending": 37 }
```

`pending` and `state` are derived from the three counters rather than stored. A seek on the primary
key, flat in the batch's size.


## Recorded attempt starts

Job list/detail responses carry nullable `lastExecution: { executionId, attemptNumber, startedAt }`.
It is the latest durable attempt admission observed for that job, including retries of an older
execution ID. Null means no recorded start (also for older data), not necessarily a job that never ran.
The snapshot survives history retention, so the referenced execution detail can return 404.

Execution list/detail responses carry nullable `lastStartedAttempt: { number, startedAt }`.
This persists independently of the latest completed `lastAttempt`. During a queued retry, it can
still describe the preceding attempt. The existing `firedAt` is current claim acquisition and must
not be used as actual start. Missing handlers and cancellation before admission have no recorded start.
See [the timing and expansion contract](../06-data/attempt-start-expansion.md) for the commit/invocation
boundary, clock assumptions and upgrade procedure.

They also carry nullable `context`: current `jobName`, `activeAttemptNumber`, retry eligibility
`nextAttemptAt`, terminal `finishedAt`, `lastFinishedAttempt: { number, finishedAt, outcome }`,
`attemptStartRecorded`, `startedRunner` and `startedNodeId`. The latter two describe the recorded
admission, including a previous attempt when a retry waits. Apply `attemptStartRecorded` before
using them as the current attempt's runner/node. Timing is matched by both number and ownership
token, without exposing the token. Lists include no error text. See the
[read contract and schema expansion](../06-data/execution-context-expansion.md).

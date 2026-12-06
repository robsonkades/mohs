# Tuning

Status: Active · Last Reviewed: 2026-09-05 · Source of Truth: Repository

## Start by knowing what you are optimising for

The defaults are **latency-oriented**: a 25 ms poll floor gives fast dispatch on an idle system, and
the adaptive backoff keeps the idle cost low. They are **not** throughput-oriented, and the single
most instructive measurement in the project makes that concrete:

| Measured benchmark configuration | Drain throughput |
| --- | --- |
| `poll=5s`, `batch=50` | **10/s** — the arithmetic ceiling of that configuration |
| `poll=50ms`, `batch=1000`, `dispatch=1024`, events 256, Hikari 300 | ~4,000/s |

If you have a backlog and you have not tuned, you are almost certainly measuring your configuration
rather than the system.

## The knobs, ordered by impact

### 1. `dispatch-concurrency` — the master knob

It is **three things at once**:

- The node's ceiling on in-flight executions.
- The claim's per-lap budget: `min(batch-size, dispatch-concurrency − inFlight)`.
- The size of the built-in `io` runner.

| Workload | Guidance |
| --- | --- |
| I/O-bound jobs | Increase gradually while watching handler latency, database waits and pool acquisition time |
| CPU-bound jobs | Do not raise this to raise CPU parallelism. Declare a `cpu` runner and size it from the core count |
| Mixed | Size for the I/O work and route CPU work to a `cpu` runner |

Raising it increases potential pressure on the connection pool and every downstream dependency.
Measure those resources before changing their limits; virtual threads do not add database capacity.

### 2. `batch-size` and `claim-rounds` — under backlog

| Knob | Effect |
| --- | --- |
| `batch-size` | Rows per claim statement. Higher amortises the claim's fixed cost |
| `claim-rounds` | How many claims one tick may chain while batches keep coming back full |

`claim-rounds` exists to loosen the coupling between throughput and `poll-interval`. Measured:

| Poll | Rounds | Throughput |
| --- | --- | --- |
| 50 ms | 1 | 4,023 / 4,222 |
| 250 ms | 1 | 2,277 |
| **250 ms** | **8** | **3,605 / 3,739** — +58–64% over the control |
| 1 s | 8 | 2,134 |

So a longer poll with more rounds recovers most of the throughput of a short poll — useful when you
want fewer, larger interactions with the database.

Each tick checks the session before starting its rounds. The built-in JDBC dialects use a read between renewals.
The renewal deadline is one third of the node lease TTL and includes time spent in database calls.
Long claim rounds can delay renewal and allow the session to expire while work is in flight. The budget is
`node-lease-ttl / 4`, checked at each lap boundary **and at each shard probe**. A longer tick also
delays the timeout and cancel signals — one more reason for rounds to be few.

### 3. `poll-interval` and `max-poll-interval` — the latency/cost trade

| Goal | Setting |
| --- | --- |
| Lowest dispatch latency | Low `poll-interval` (25 ms default) |
| Lowest idle cost | High `max-poll-interval` |
| **Lowest cross-node dispatch latency** | **Low `max-poll-interval`** — this is the knob for it |

An enqueue wakes the local JVM. Other nodes discover the job when they poll. In an idle four-node
benchmark, the node that received the POST dispatched at p50 25 ms. The other three recorded
p50s of 504, 612 and 844 ms. `max-poll-interval` caps the sleep between ticks. Dispatch also
includes time spent running the tick, acquiring the job and handing it off. An upcoming trigger
can shorten the sleep to the poll floor, and the node's renewal deadline can shorten it further.

### 4. The connection pool

The actual Hikari pool's `connection-timeout` must be strictly below `mohs.engine.node-lease-ttl`;
boot rejects an equal or longer wait. This also covers Spring delegating proxies. Configure other
pools and opaque wrappers explicitly: Mohs cannot inspect their acquisition timeout. A JDBC query
timeout starts after acquisition and does not cover this wait; passing the check alone does not
guarantee that every combination of slow operations fits inside the lease.

```yaml
spring:
  datasource:
    hikari:
      connection-timeout: 3000    # low — fail fast rather than queue
```

The tuned benchmark used a large pool for a deliberately high-concurrency experiment. Treat that as
a measurement record, not a production recommendation. Size the pool from observed concurrent
database use by handlers, the engine and the host application, while respecting the database's
connection budget.

**Do not override transaction isolation globally** without reviewing the
[transaction contracts](../04-engineering/transactions.md). Store operations declare their required
isolation and compatible host-transaction behavior. The current schema uses canonical installers.

### 5. `event-concurrency`

Only matters if you have listeners doing real work. The publisher **drops** events when saturated
(by contract), so a low value with heavy listeners means silent loss — visible as a WARN, not as a
metric.

### 6. `node-lease-ttl` — recovery versus tick floor

| Lower it | Raise it |
| --- | --- |
| Faster recovery after a crash (bounded by the remaining lease lifetime) | Fewer heartbeat writes |
| Forces a faster minimum tick cadence (`TTL/3`) | Allows a slower idle cadence |
| Shrinks the claim lap budget and the firing sweep's budget (both `TTL/4`) | |

**The validated floor is 12 s** — below it the boot fails naming the property. One tick sleeps up to
a third of the TTL and then spends up to 7 s on the idempotency prune and the queue-depth count, so
a shorter promise expires while the node is alive and working. The rate-limit bucket's internal 2 s
statement timeout has to fit inside the same budget, or the ceiling that protects the heartbeat
becomes what consumes it.

### 7. Group commit

On by default at 256 results / 5 ms. The only knob is the opt-out:

```yaml
mohs:
  engine:
    completion-flush-on-every-result: true
```

Turn it off only if you cannot accept the short batching window between handler completion and a
durable result. The nominal flush interval is 5 ms, but scheduling and database latency can extend
wall-clock time. The cost of opting out is a synchronous commit per execution, which measurements
put at the top of the wait profile (`LWLock:WALWrite`).

## Configuration experiments

### Backlog throughput experiment

```yaml
mohs:
  engine:
    poll-interval: 50ms
    max-poll-interval: 1s
    batch-size: 500
    claim-rounds: 4
    dispatch-concurrency: 512
    event-concurrency: 64
spring:
  datasource:
    hikari:
      connection-timeout: 3000
```

Increase dispatch and pool capacity independently and keep only changes supported by measurements.

### Cross-node latency experiment

For a latency-sensitive two-worker SQL Server deployment, start with a 100 ms ceiling on both workers.

```yaml
mohs:
  engine:
    poll-interval: 25ms
    max-poll-interval: 100ms
```

A SQL Server benchmark submitted 18 jobs/s to one worker at a time, with 16 dispatch slots
and 14 connections per worker. The table shows p95 from scheduled time to recorded attempt start
for manual `slow-job` executions on the **other** worker. Each block used a different HTTP receiver.
The last column counts shard visibility queries across both workers while the queue was empty
and scheduled triggers were paused.

| Poll ceiling | p95 with POSTs to worker 1 | p95 with POSTs to worker 2 | Idle visibility queries/s |
| --- | ---: | ---: | ---: |
| 2 s (default) | 199 ms | 206 ms | 1.2 |
| 200 ms | 146 ms | 201 ms | 10.0 |
| 100 ms | 153 ms | 157 ms | 18.8 |

Keep the 2 s default when idle database traffic is the priority. At 100 ms, the two workers
together issued an additional 1.5–1.7 visibility queries/s under load and about 17.6/s when idle.
At 200 ms the idle cost was about half that of 100 ms, and the latency benefit varied across runs.

### CPU-bound work

```yaml
mohs:
  engine:
    dispatch-concurrency: 64     # the io runner and the claim bound
  runners:
    heavy:
      mode: cpu
      core-size: 8
      max-size: 8
      queue-capacity: 32
```

```java
@OnDemandJob(id = "render-report", runner = "heavy")
void render(ReportRequest r) { … }
```

Note the CPU runner defaults: `max-size = core-size` (a fixed pool — more threads than cores does not
help CPU-bound work) and `queue-capacity = 0` (direct hand-off: it grows to `max-size`, then rejects
immediately, with no hidden queue).

### Minimal footprint

```yaml
mohs:
  engine:
    poll-interval: 1s
    max-poll-interval: 30s
    batch-size: 20
    dispatch-concurrency: 16
```

Once idle, each worker issues one shard visibility query per claim round. Its sleep interval is bounded by both `max-poll-interval` and one third of the node lease TTL.

## Database-side tuning

### PostgreSQL

Use the current installer for storage settings. READY/LEASED transitions update mohs_work; terminal completion deletes it. Measure vacuum and fillfactor choices for this mixed churn. Beyond that:

| Setting | Note |
| --- | --- |
| `synchronous_commit` | The single biggest lever on commit-bound throughput. Turning it off trades durability for speed — **a decision, not a tuning tweak** |
| `max_connections` | Must cover every node's pool |
| Autovacuum on the hot tables | Already tuned in the schema; monitor for a long-running transaction holding back the xmin horizon |

### SQL Server

| Setting | Note |
| --- | --- |
| `READ_COMMITTED_SNAPSHOT ON` | **Required — the boot refuses without it**. It is what keeps every read non-blocking and correct on the hot tables; monitor the `tempdb` version store it introduces |
| `idle_in_transaction`-equivalent timeouts | Relevant to the frozen-node scenario documented in [resilience](../04-engineering/resilience.md) |

### MySQL

The engine sets `READ COMMITTED` explicitly on the claim, the completion and the trigger firing, so
the server default (`REPEATABLE READ`) does not matter for those. It **does** matter for anything a
host application does around a Mohs call.

## Diagnosing where the ceiling is

| `mohs.claim.batch.size` | `inflight / capacity` | Diagnosis | Action |
| --- | --- | --- | --- |
| Full | Low | **Claim-bound** | Raise `claim-rounds` or `batch-size`; lower `poll-interval` |
| Small | High | **Dispatch-bound or slow handlers** | Inspect handler and pool latency, then adjust the constrained resource |
| Small | Low | Idle | Nothing to tune |
| Full | High | Both saturated | Add nodes |

Then look at `mohs.claim.latency` p99: if it is rising while the batch size stays full, the database
is the wall, not the configuration.

## Tuning that is not available

| Wish | Status |
| --- | --- |
| Retry backoff base/cap/jitter | Internal constants (1 s / 10 min) |
| Group-commit size and interval | Internal (256 / 5 ms); only the opt-out is a property |
| Shard count | **Fixed at 64.** Changing it would require a data migration |
| SSE stream interval | Fixed at 2 s |
| Reclaim, firing and misfire caps | Internal (500 / 500 / 1,440) |
| Rate-limit lock timeout | Internal (2 s) |
| Per-job priority weights | Fixed by the enum |

## The measurement discipline to copy

Before changing anything:

1. Record a baseline on **your** hardware, with the harnesses in `mohs-benchmark`.
2. Change **one** variable.
3. Re-measure with the **same** binary and the **same** session — session drift between rounds is
   real, and the benchmark scripts use a palindromic ordering (`1,2,4,4,2,1`) precisely to neutralise
   it.
4. Discard the first round of each cell as warm-up.
5. Attribute the change to a mechanism, not to a coincidence.

The codebase holds itself to this, and several plausible optimisations were reverted because the
number did not support them. See
[benchmark methodology](benchmarks.md).

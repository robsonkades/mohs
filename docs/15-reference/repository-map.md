# Repository map

Status: Active · Last Reviewed: 2026-12-05 · Source of Truth: Repository

```text
mohs/
├── pom.xml                      the reactor root: io.github.robsonkades:mohs-parent:0.0.1-SNAPSHOT
├── mvnw · mvnw.cmd · .mvn/      the Maven Wrapper
├── LICENSE · NOTICE             Apache 2.0; NOTICE records the vendored cron adaptation
├── README.md                    the entry point
│
├── mohs-cron/                   seconds-first cron parsing, vendored, self-contained
├── mohs-api/                    THE PUBLIC API — 100% contract, module-info.java
├── mohs-engine/                 the coordinator, dispatch and persistence/clock ports
├── mohs-store-jdbc/             JDBC adapters, dialects, canonical schema installers
├── mohs-rest/                   the operational REST API v1
├── mohs-ui/                     the dashboard — no Java, only the built bundle
├── mohs-test/                   the test kit: MutableClock, InMemoryJobStore
├── mohs-spring-boot-starter/    the composition root
├── mohs-demo/                   a development application — NEVER published
├── mohs-benchmark/              load and chaos harnesses — NEVER published
├── mohs-bom/                    the bill of materials (deliberately parentless)
│
└── docs/                        current documentation and review reports
```

## Where the important things live

| Looking for | Path |
| --- | --- |
| **The public API** | `mohs-api/src/main/java/io/mohs/core/` |
| The facade | `mohs-api/.../io/mohs/core/Mohs.java` |
| What a job is | `mohs-api/.../io/mohs/core/definition/JobDefinition.java` |
| **The engine loop** | `mohs-engine/.../io/mohs/engine/Engine.java` |
| The dispatch pipeline | `mohs-engine/.../io/mohs/engine/Dispatcher.java` |
| The persistence ports | `mohs-engine/.../io/mohs/engine/{JobStore,WorkQueue,LeaseStore,HistoryStore,…}.java` |
| **The claim SQL** | `mohs-store-jdbc/.../io/mohs/store/jdbc/delegate/` |
| **The schema** | `mohs-store-jdbc/src/main/resources/schema-*.sql` |
| **The properties** | `mohs-spring-boot-starter/.../io/mohs/autoconfigure/MohsProperties.java` |
| **The bean wiring** | `mohs-spring-boot-starter/.../io/mohs/autoconfigure/MohsAutoConfiguration.java` |
| The `@MohsJob` scanner | `mohs-spring-boot-starter/.../io/mohs/autoconfigure/MohsJobScanner.java` |
| **The architecture rules** | The reactor's own module graph — see [boundaries and fitness functions](../02-architecture/boundaries-and-fitness-functions.md) |
| **The chaos and load harnesses** | `mohs-benchmark/src/test/java/io/mohs/store/jdbc/*Scenario.java` |
| The benchmark scripts | `mohs-benchmark/scripts/*.ps1` |
| The dashboard source | `mohs-ui/frontend/src/` |

## Module layout in detail

### `mohs-api` — the published contract

```text
mohs-api/src/main/java/
├── module-info.java                    exports all seven packages
└── io/mohs/core/
    ├── Mohs · JobRequestScheduler · MohsLifecycle · EngineState
    ├── Batch · BatchBuilder · ExecutionQuery
    ├── JobSnapshot · NodeSnapshot · RunnerSnapshot
    ├── RateLimitSnapshot · BatchSnapshot · OverviewSnapshot · ThroughputReading
    ├── job/          JobKey · JobRef · JobRequest
    ├── schedule/     Schedule (sealed) · CronSpec · IntervalSpec · OnDemandSpec · Misfire
    ├── definition/   JobDefinition · @MohsJob · @RecurringJob · @OnDemandJob
    │                 JobOptions · JobRegistration · DefinitionSource
    ├── execution/    Execution · Attempt · ExecutionId · ExecutionState
    │                 JobContext · Priority
    ├── event/        ExecutionEvent (sealed, 8 variants) · ExecutionListener
    │                 ExecutionInterceptor · @OnExecution · ExecutionEventType
    └── resource/     MohsRunner · RunnerMode · RateLimit · ExecutionWindow
```

The subpackage dependency graph is **acyclic** — a convention nothing in the build verifies since the
ArchUnit suite went away.

### `mohs-engine` — the loop and the ports

```text
io/mohs/engine/
├── Engine.java                  the poll loop; implements MohsLifecycle
├── MohsImpl.java                implements Mohs
├── Dispatcher.java              invokes handlers; maps outcomes
├── CompletionBatcher.java       group commit
├── InputCodec.java               typed JSON snapshot validation and decoding
├── RunnerRegistry · MohsExecutors · HandlerRegistry · ExecutionWindowRegistry
├── FiringPlanner · NextFireCalculator · RetrySchedule · Shards   (pure logic)
├── CancellationSignal · EngineMetrics · EngineSettings
├── ExecutionEventPublisher
├── StoredJob · StoredNode                                        (read forms)
└── PORTS: JobStore · WorkQueue · LeaseStore · HistoryStore · NodeStore
          BatchStore · RateLimitStore · TriggerFirer · SubmissionStore
          SyncableClock · JobHandler
```

### `mohs-store-jdbc` — the adapters

```text
main/java/io/mohs/store/jdbc/
├── Jdbc{Job,WorkQueue,Lease,History,Node,Batch,RateLimit}Store · JdbcTriggerFirer
├── JdbcSubmissionStore · JdbcSupport · JdbcTimestamps
├── DatabaseClock
└── delegate/ JdbcDelegate · {H2,Postgres,MySql,SqlServer}JdbcDelegate · ClaimedReady

main/resources/
└── schema-{h2,postgresql,mysql,sqlserver}.sql        canonical first-release installers
```

Note: `src/test/java` also contains **`io.mohs.engine`** tests (`EngineTest`, `DispatcherTest`,
`CompletionBatcherTest`, `JdbcSubmissionFacadeTest`) — engine tests that need a real store, living
where the store is. This split package is also why the module carries only an
`Automatic-Module-Name` rather than a `module-info`.

### `mohs-rest` — one subpackage per controller

```text
io/mohs/rest/
├── ApiPaths · ActorResolver · HeaderActorResolver
├── CursorPage · AcceptedExecutionResponse · RuntimePatchResponse · ExecutionLocations
├── error/       domain exceptions + RestExceptionHandler
├── overview/    OverviewController · OverviewStreamBroadcaster · OverviewResponse · ThroughputView
├── job/         JobsController · JobResponse · ScheduleView (sealed) + views · ScheduleJobRequest
├── execution/   ExecutionsController · ExecutionResponse · ExecutionSummaryResponse · AttemptResponse
├── batch/       BatchesController · BatchResponse · BatchState
├── ratelimit/   RateLimitsController · RateLimitResponse · RateLimitPatchRequest
├── runner/      RunnersController · RunnerResponse
└── node/        NodesController · NodeResponse
```

The 1:1 mapping between subpackage and controller is a **navigability rule**, not an accident.

### `mohs-ui` — the dashboard

```text
mohs-ui/
├── pom.xml                       frontend-maven-plugin + resource copy
└── frontend/
    ├── package.json · vite.config.ts · tsconfig*.json
    ├── index.html
    ├── public/                   favicon, logo
    └── src/
        ├── main.tsx · router.tsx · index.css
        ├── pages/                Overview · Jobs · Executions · RateLimits · Runners
        ├── components/           app shell + 20 domain components
        ├── components/ui/        24 shadcn primitives
        ├── lib/                  api.ts, hooks, formatting, live updates
        └── types/api.ts          the wire types, mirroring io.mohs.rest
```

Built output goes to `target/classes/mohs-ui-webapp`, served under `/mohs-ui` — deliberately **not**
`classpath:/static`, which Spring Boot serves at `/`.

### `mohs-benchmark` — the evidence

```text
mohs-benchmark/
├── src/test/java/io/mohs/store/jdbc/
│   ├── ScenarioCluster.java              N engines in one JVM, real PostgreSQL
│   └── *Scenario.java                    load, query and diagnostic scenarios selected by name
└── scripts/
    ├── chaos-recovery.ps1                S6 (kill -9) · S8 (db pause) · SUSPEND (freeze)
    ├── cluster-scale.ps1                 Idle · Drain · Latency, N node-processes
    ├── write-amplification.ps1           commits, tuple versions, WAL per execution
    ├── soak.ps1                          sustained SQL workload and scoped accounting
    ├── api-load.ps1                      API acceptance workload
    └── benchmark-support.ps1             schema checks and canonical SQL seed
```

## Directories that are build output

Generated and absent from git: `*/target/` (including `mohs-ui/target/frontend/<node-version>/`),
`mohs-ui/frontend/node_modules/`, `mohs-ui/frontend/dist/`.

## What `docs/` does not carry

There is no decision log and no archive of superseded design documents. **The documentation in
`docs/` was written from the source code**, and it is meant to be read against the source code: where
a document and the code disagree, the code is authoritative and the document is a bug.

An argument that explains why something is not the obvious thing lives in the document that owns the
subject, or in a comment on the code itself — never behind a reference number a reader has to chase.

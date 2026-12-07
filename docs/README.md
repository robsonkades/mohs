# Mohs Documentation

Status: Active · Last Reviewed: 2026-12-06 · Source of Truth: Repository (`io.github.robsonkades:mohs-parent` 0.0.1-SNAPSHOT)

Mohs is an **embedded job scheduling library for Java 25 / Spring Boot 4**. It is not a server you
deploy: it is a set of jars an application declares, backed by the application's own relational
database. These guides cover integration, job behavior, the dashboard, configuration and operations.
Start with the [getting started guide](01-overview/getting-started.md) to run a local instance.

> **Reading rule.** Where this documentation and the code disagree, the code wins. Sections that
> could not be determined from the repository are marked `Unknown` rather than filled in.

---

## Start here

| If you are… | Read, in this order |
| --- | --- |
| New to the project | [Getting started](01-overview/getting-started.md) → [Product overview](01-overview/product-overview.md) → [Architecture overview](02-architecture/architecture-overview.md) → [Local development](14-development/local-development.md) |
| Integrating Mohs into an app | [Capabilities](01-overview/capabilities.md) → [Create and schedule jobs](05-api/programmatic-jobs.md) → [Java API](05-api/java-api.md) → [Configuration reference](07-configuration/configuration-reference.md) |
| Operating it in production | [Dashboard](13-operations/dashboard.md) → [Startup & shutdown](13-operations/startup-and-shutdown.md) → [Runbook](13-operations/runbook.md) → [Troubleshooting](13-operations/troubleshooting.md) → [Security](08-security/security-overview.md) |
| Reviewing the design | [Module architecture](02-architecture/module-architecture.md) → [Boundaries and fitness functions](02-architecture/boundaries-and-fitness-functions.md) |
| Tuning performance | [Performance guide](10-performance/README.md) → [Tuning](10-performance/tuning.md) → [Benchmarks](10-performance/benchmarks.md) |

---

## Table of contents

### [1. Overview](01-overview/README.md)

- [Getting started](01-overview/getting-started.md) — run the demo and integrate the starter
- [Product overview](01-overview/product-overview.md) — what Mohs is, what it solves, boundaries
- [Capabilities](01-overview/capabilities.md) — the feature inventory, each with its status
- [System context](01-overview/system-context.md) — actors, external systems, deployment shape
- [Glossary](01-overview/glossary.md) — the project's vocabulary

### [2. Architecture](02-architecture/README.md)
- [Architecture overview](02-architecture/architecture-overview.md) — style, layers, dependency rules
- [Module architecture](02-architecture/module-architecture.md) — the eleven Maven modules
- [Package architecture](02-architecture/package-architecture.md) — packages and their contracts
- [Domain model](02-architecture/domain-model.md) — aggregates, value objects, invariants
- [Execution lifecycle](02-architecture/execution-lifecycle.md) — the state machine and who owns it
- [Clustering and liveness](02-architecture/clustering-and-liveness.md) — sharding, leases, fencing, the reaper
- [Boundaries and fitness functions](02-architecture/boundaries-and-fitness-functions.md) — the rules enforced by tests

### [3. Functional](03-functional/README.md)
- [Job definition and registration](03-functional/job-definition-and-registration.md)
- [Scheduling and triggers](03-functional/scheduling-and-triggers.md)
- [Claim and dispatch](03-functional/claim-and-dispatch.md)
- [Retry and failure handling](03-functional/retry-and-failure.md)
- [Cancellation and timeouts](03-functional/cancellation-and-timeouts.md)
- [Batches](03-functional/batches.md)
- [Rate limits and execution windows](03-functional/rate-limits-and-windows.md)
- [Idempotency](03-functional/idempotency.md)

### [4. Engineering](04-engineering/README.md)
- [Coding standards](04-engineering/coding-standards.md)
- [Design patterns in use](04-engineering/design-patterns.md)
- [Concurrency model](04-engineering/concurrency.md)
- [Error handling](04-engineering/error-handling.md)
- [Executable catalog](04-engineering/executable-catalog.md) — publication, retirement and worker compatibility
- [Transactions](04-engineering/transactions.md)
- [Resilience](04-engineering/resilience.md)
- [Extensibility](04-engineering/extensibility.md)

### [5. API](05-api/README.md)
- [API overview](05-api/api-overview.md)
- [REST endpoints](05-api/endpoints.md)
- [Error model (RFC 7807)](05-api/error-model.md)
- [Create and schedule jobs](05-api/programmatic-jobs.md) — typed requests, method references and named recurrences
- [Java API](05-api/java-api.md)
- [Dashboard SSE stream](05-api/streaming.md)

### [6. Data](06-data/README.md)
- [Data model](06-data/data-model.md)
- [Schema reference](06-data/schema.md)
- [Indexes](06-data/indexes.md)
- [Migrations](06-data/migrations.md)
- [Dialects](06-data/dialects.md)
- [Data lifecycle and retention](06-data/data-lifecycle.md)

### [7. Configuration](07-configuration/README.md)
- [Configuration reference](07-configuration/configuration-reference.md) — every `mohs.*` property

### [8. Security](08-security/README.md)
- [Security overview](08-security/security-overview.md) — what exists, and what deliberately does not

### [9. Observability](09-observability/README.md)
- [Metrics](09-observability/metrics.md)
- [Logging](09-observability/logging.md)
- [Health and diagnostics](09-observability/health-and-diagnostics.md)

### [10. Performance](10-performance/README.md)
- [Performance guide](10-performance/README.md)
- [Tuning](10-performance/tuning.md)
- [Benchmarks and harnesses](10-performance/benchmarks.md)

### [11. Testing](11-testing/README.md)
- [Testing strategy](11-testing/testing-strategy.md)
- [API volume test](11-testing/api-volume-test.md)

### [12. Build](12-build/README.md)
- [Build system](12-build/build-system.md)
- [Modules and publishing](12-build/modules.md)

### [13. Operations](13-operations/README.md)

- [Using the dashboard](13-operations/dashboard.md) — navigation, filters, live updates and actions
- [Startup and shutdown](13-operations/startup-and-shutdown.md)
- [Deployment](13-operations/deployment.md)
- [Runbook](13-operations/runbook.md)
- [Troubleshooting](13-operations/troubleshooting.md)

### [14. Development](14-development/README.md)
- [Local development](14-development/local-development.md)
- [Contributing](14-development/contributing.md)

### [15. Reference](15-reference/README.md)
- [Technology stack](15-reference/technology-stack.md)
- [Repository map](15-reference/repository-map.md)

---

## Conventions used in this documentation

Every functional statement carries one of these status markers when its maturity is not obvious:

| Marker | Meaning |
| --- | --- |
| **Implemented** | Code exists, is wired, and is covered by tests |
| **Implemented, not wired** | Code exists and is tested in isolation, but no bean/route exposes it |
| **Partially implemented** | Works for some inputs/paths only; limits are stated |
| **Referenced, not implemented** | A name or attribute exists in the API but has no behaviour behind it |
| **Not present** | Searched for and absent from the repository |
| **Unknown** | Cannot be determined from the repository alone |

Source references use repository-relative paths, e.g. `mohs-engine/src/main/java/io/mohs/engine/Engine.java`.

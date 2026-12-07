# Mohs

**Job scheduling for Java 25 and Spring Boot 4** — an embedded library, backed by your own relational
database, built for clustered deployments.

[![License](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-25-orange.svg)](https://openjdk.org/projects/jdk/25/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2.0-green.svg)](https://spring.io/projects/spring-boot)

The name comes from the Mohs hardness scale.

[Getting started](docs/01-overview/getting-started.md) ·
[Documentation](docs/README.md) ·
[Dashboard guide](docs/13-operations/dashboard.md) ·
[API reference](docs/05-api/api-overview.md) ·
[Operations](docs/13-operations/README.md)

---

## What it is

Add one dependency, point a `DataSource` at a database, annotate a method:

```java
import io.mohs.core.job.JobRequest;

public record SendInvoice(long invoiceId) implements JobRequest {
}
```

```java
import io.mohs.core.definition.OnDemandJob;
import org.springframework.stereotype.Component;

@Component
class Invoices {
    private final InvoiceMailer mailer;

    Invoices(InvoiceMailer mailer) {
        this.mailer = mailer;
    }

    @OnDemandJob("send-invoice")
    void send(SendInvoice request) {
        mailer.send(request.invoiceId());
    }
}
```

Inject `JobRequestScheduler jobs` into the calling service. Each submission snapshots its own data.

```java
jobs.enqueue(new SendInvoice(4711));
jobs.scheduleAt(new SendInvoice(4712), when);
```

To register a service method programmatically, use `JobRegistration.forRequest` for synchronous
work or `forAsyncRequest` when the method returns a `CompletionStage`. Callers use the same
scheduler to submit individual requests and atomic batches. See
[Programmatic jobs](docs/05-api/programmatic-jobs.md) for examples, including named recurrences
and explicit job references.

## What it gives you

| | |
| --- | --- |
| **Durable work and retries** | Accepted work survives process failure and is retried through its configured budget. Handlers can run again after an unknown result; external effects need their own idempotency |
| **Cluster coordination in the database** | Durable sessions, schedule-revision CAS, guarded acquisition, per-job capacity reservation and atomic fenced completion |
| **Automatic recovery** | A peer atomically revokes an expired session before recovering its work through the retry budget. Owned writes match the session, a fresh `claim_token` and the attempt; an obsolete grant cannot complete a newer acquisition |
| **Four schedule kinds** | Seconds-first cron with Quartz extensions, fixed rate, fixed delay, on demand — with DST fall-back suppression and three misfire policies |
| **Cooperative cancellation** | Per-attempt timeouts, a shutdown drain with escalation, and an optional watchdog bound |
| **Idempotent invocation** | `Idempotency-Key` deduplication that composes with your transaction as a savepoint |
| **Batches** | Atomic creation and durable member counters, with a queryable completion snapshot and best-effort global listeners |
| **Cluster-wide rate limits and exclusion windows** | Token buckets and firing exclusions, referenced by name |
| **An operational REST API and dashboard** | Both opt-in, served on your server, inside your security |
| **Metrics out of the box** | `mohs.*` through Micrometer, always on |

## Operational dashboard

Open **Visão geral** to see completed executions over the last hour, six hours or day. The page
flags gaps in historical coverage and links paused jobs and failed executions to their details.
**Capacidade** shows dispatch occupancy across running nodes. Select a node to inspect its runners or a throughput policy to see the shared token balance.

![Visão geral in the H2 demo, showing one hour of execution history, paused jobs and runner occupancy](docs/assets/dashboard/overview.png)

Expand **Diagnóstico operacional** below the recent executions to see live samples from the last
five minutes of your browser session. Hover over the chart to read executions per second on the
left axis and queue, running and retry counts on the right.

![Live diagnostic chart showing execution rate and a burst of running demo jobs, with a sample tooltip](docs/assets/dashboard/activity-chart.png)

<table>
  <tr>
    <td width="50%">
      <img src="docs/assets/dashboard/jobs.png" alt="Jobs page filtered by name and active state">
    </td>
    <td width="50%">
      <img src="docs/assets/dashboard/execution-details.png" alt="Completed invoice demo execution with its runner, attempt number and timeline">
    </td>
  </tr>
  <tr>
    <td align="center"><sub>Active jobs matching the search term “example”</sub></td>
    <td align="center"><sub>Scheduled, admitted and completed times for one attempt</sub></td>
  </tr>
</table>

The UI is served at `/mohs-ui/` by the host application. It has no authentication layer of its own;
protect it and `/api/mohs/**` with the host security configuration. See the
[dashboard guide](docs/13-operations/dashboard.md) for navigation, live updates and action semantics.

## Quick start

For a complete walkthrough, see [Getting started](docs/01-overview/getting-started.md).

```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>io.github.robsonkades</groupId>
      <artifactId>mohs-bom</artifactId>
      <version>${mohs.version}</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>

<dependencies>
  <dependency>
    <groupId>io.github.robsonkades</groupId>
    <artifactId>mohs-spring-boot-starter</artifactId>
  </dependency>

  <!-- optional: the operational dashboard at /mohs-ui -->
  <dependency>
    <groupId>io.github.robsonkades</groupId>
    <artifactId>mohs-ui</artifactId>
  </dependency>
</dependencies>
```

```yaml
mohs:
  jdbc:
    dialect: postgresql     # the ONE mandatory property — never auto-detected
```

Everything else has a default — but **you install the schema before starting the application.** Mohs
executes no DDL: it never creates, alters or migrates a table. Apply `schema-<dialect>.sql`, which
ships inside `mohs-store-jdbc`'s jar:

```bash
psql -U postgres -d yourdb -f schema-postgresql.sql
```

Without it, the first write fails at boot with the driver's own message
(`relation "mohs_rate_limits" does not exist`). This first-release baseline ships one canonical
installer per database and no historical upgrade chain. See [schema installation](docs/06-data/migrations.md).
An embedded library does not run DDL against a database it does not own.

## Architecture at a glance

```mermaid
flowchart TB
    subgraph app["Your application (one node)"]
        code["@MohsJob methods · the Mohs facade"]
        engine["io.mohs.engine — the poll loop, dispatch, retry, the reaper"]
        store["io.mohs.store.jdbc — Data Mappers, delegates"]
        rest["io.mohs.rest — REST v1 (opt-in)"]
        ui["mohs-ui — the dashboard (opt-in)"]
    end
    db[("Your database<br/>PostgreSQL · MySQL 8+ · SQL Server")]
    peers["Peer nodes — same app, same database"]

    code --> engine --> store --> db
    ui --> rest --> code
    peers -.->|"the database arbitrates claim, ownership and sharding"| db
```

Eleven Maven modules, ports and adapters, with the boundaries **executable by the reactor itself**:
`mohs-api` cannot see `mohs-engine`, and `mohs-rest` cannot see it either.

The schema has **eight tables**. `mohs_work` holds queued and acquired work; execution snapshots,
the latest attempt and idempotency receipts have separate retention. Active-work indexes stay
separate from history, while database resources and cleanup remain shared. The
[data model](docs/06-data/data-model.md) describes these contracts; the
[benchmark guide](docs/10-performance/benchmarks.md) explains how to measure backlog and progress.

## Technology

| | |
| --- | --- |
| Java 25, Spring Boot 4.2.0 (imported as a BOM, not inherited as a parent) | |
| PostgreSQL · MySQL 8.0+ · SQL Server in production; H2 for dev, with a boot WARN | |
| Jackson 3, Micrometer, SLF4J, JSpecify, UUIDv7 | |
| React 19 + TanStack + Tailwind for the dashboard | |
| **No** message broker, HTTP client, cloud SDK, cache or ORM | |

## Repository layout

```text
mohs-cron/                   seconds-first cron parsing, vendored, self-contained
mohs-api/                    THE PUBLIC API — 100% contract
mohs-engine/                 execution, coordination and persistence ports
mohs-store-jdbc/             JDBC adapters, dialects, canonical installers
mohs-rest/                   the operational REST API v1
mohs-ui/                     the dashboard — no Java, only the built bundle
mohs-test/                   the test kit: MutableClock, InMemoryJobStore
mohs-spring-boot-starter/    the composition root
mohs-demo/                   a development application — never published
mohs-benchmark/              load and chaos harnesses — never published
mohs-bom/                    the bill of materials
docs/                        the documentation
```

## Build, test, run

```bash
./mvnw clean verify                     # everything, including the frontend
./mvnw verify -Dskip.frontend=true      # backend only — never for a published jar
./mvnw test -pl mohs-engine -Dtest=ShardsTest

./mvnw -pl mohs-demo -am install -DskipTests
./mvnw -pl mohs-demo spring-boot:run \
  -Dspring-boot.run.arguments="--server.address=127.0.0.1 --mohs.api.enabled=true"
```

**Docker is required** for `mohs-store-jdbc` and `mohs-benchmark` (Testcontainers). Without it,
container-backed tests fail on `Could not initialize class *TestSupport` — an environment failure, not
a regression.

## Documentation

**Full documentation: [`docs/`](docs/README.md)**

| If you are… | Start at |
| --- | --- |
| New to the project | [Getting started](docs/01-overview/getting-started.md) · [Product overview](docs/01-overview/product-overview.md) |
| Integrating Mohs | [Java API](docs/05-api/java-api.md) · [Configuration reference](docs/07-configuration/configuration-reference.md) |
| Operating it | [Dashboard](docs/13-operations/dashboard.md) · [Runbook](docs/13-operations/runbook.md) · [Troubleshooting](docs/13-operations/troubleshooting.md) · [Security](docs/08-security/security-overview.md) |
| Reviewing the design | [Architecture overview](docs/02-architecture/architecture-overview.md) · [Execution lifecycle](docs/02-architecture/execution-lifecycle.md) |
| Contributing | [Local development](docs/14-development/local-development.md) · [Contributing](docs/14-development/contributing.md) |

## Two things to read before production

1. **The REST API has no authentication.** It is off by default, and enabling it logs a WARN naming
   exactly what it can do. Put a `SecurityFilterChain` in front of `/api/mohs/**`, `/mohs-ui` and
   `/mohs-ui/**`.
   See [security](docs/08-security/security-overview.md).
2. **History retention is opt-in.** `mohs_execution` and `mohs_batches` grow
   forever unless you set `mohs.engine.history-retention` (default `0s`, meaning keep everything);
   with a window the engine sweeps terminal history hourly. `mohs_idempotency` is bounded separately
   by `mohs.engine.idempotency-retention` (default `7d`) — which is the deduplication window itself,
   not just housekeeping. See [data lifecycle](docs/06-data/data-lifecycle.md).

## Status

Version `0.0.1-SNAPSHOT` — **no released artefact yet**, but the release pipeline exists
(`.github/workflows/release.yml`, signed, to the Central Portal), and CI runs the full build on
push to `main` and pull requests targeting it. See the [documentation](docs/README.md) for usage
and operational requirements.

Contributing: [CONTRIBUTING.md](CONTRIBUTING.md) · Security: [SECURITY.md](SECURITY.md)

## Licence

Apache 2.0 — see [LICENSE](LICENSE).

`io.mohs.cron` is adapted from `org.springframework.scheduling.support` (Apache 2.0); the adaptation
and its one functional divergence are recorded in [NOTICE](NOTICE), which is packaged into every jar's
`META-INF`.

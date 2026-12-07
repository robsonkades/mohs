# Getting started

Status: Active · Last Reviewed: 2026-12-06 · Source of Truth: Repository

This guide runs the demo first, then shows the minimum integration in a Spring Boot application.
Mohs requires Java 25, a `DataSource` and a schema installed before the application starts.

## Run the demo from this repository

```bash
./mvnw -pl mohs-demo -am install -DskipTests
./mvnw -pl mohs-demo spring-boot:run \
  -Dspring-boot.run.arguments="--server.address=127.0.0.1 --mohs.api.enabled=true"
```

Open `http://127.0.0.1:8080/mohs-ui/`. The demo uses embedded H2, registers example jobs and
starts recording execution history. Open **Jobs** to inspect a definition or **Execuções** to see
a recorded attempt. The [dashboard guide](../13-operations/dashboard.md) shows both screens.
For production, choose PostgreSQL, MySQL 8 or SQL Server. To see two nodes in the dashboard, follow [Run two demo nodes on SQL Server](../14-development/local-development.md#run-two-demo-nodes-on-sql-server).

## Add Mohs to an application

Import the BOM and add the starter plus the driver for your database:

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
  <dependency>
    <groupId>org.postgresql</groupId>
    <artifactId>postgresql</artifactId>
    <scope>runtime</scope>
  </dependency>
</dependencies>
```

For an unreleased checkout, run `./mvnw install -DskipTests` in this repository first and use its
project version. Published consumers should use a released version.

Configure the dialect explicitly. Mohs deliberately does not infer it from the JDBC URL:

```yaml
spring:
  datasource:
    url: jdbc:postgresql://localhost:5432/app
    username: app
    password: ${DB_PASSWORD}
    hikari:
      connection-timeout: 3000

mohs:
  jdbc:
    dialect: postgresql
```

The real Hikari `connection-timeout` must be shorter than `mohs.engine.node-lease-ttl`, including
when the `DataSource` is wrapped by a Spring delegate.

## Install the schema

Mohs never runs DDL. Apply the matching `schema-<dialect>.sql` from the
`mohs-store-jdbc` artifact before starting the application. For PostgreSQL:

```bash
psql -U app -d app -f schema-postgresql.sql
```

This unreleased baseline uses a fresh schema; it does not upgrade earlier development layouts. See
[schema installation](../06-data/migrations.md).

## Declare and invoke a job

Define the data that each submission will persist.

```java
package com.example.jobs;

import io.mohs.core.job.JobRequest;

public record ReportRequest(String period) implements JobRequest {
}
```

Register one handler for that request type.

```java
package com.example.jobs;

import io.mohs.core.definition.OnDemandJob;
import org.springframework.stereotype.Component;

@Component
final class Reports {

    @OnDemandJob(id = "generate-report", retries = 2, timeout = "PT5M")
    void generate(ReportRequest request) {
        // perform idempotent work
    }
}
```

Inject `JobRequestScheduler jobs` into the calling service. Use a stable idempotency key when the caller may repeat the same submission.

```java
package com.example.jobs;

import io.mohs.core.JobRequestScheduler;
import io.mohs.core.SubmissionOptions;
import io.mohs.core.event.Enqueued;
import org.springframework.stereotype.Service;

@Service
record ReportSubmissions(JobRequestScheduler jobs) {
    Enqueued submit(String period) {
        var options = SubmissionOptions.defaults()
                .withActor("billing-service")
                .withIdempotencyKey("report-" + period);
        return jobs.enqueue(new ReportRequest(period), options);
    }
}
```

For example, `submit("2026-09")` uses the same key each time that period is submitted.

For delayed jobs, named recurrences and registration with a method reference, see [programmatic jobs](../05-api/programmatic-jobs.md).

Handlers should tolerate duplicate effects after uncertain completion; finite retries do not guarantee eventual success.
The idempotency key prevents duplicate creation for the same job and key; it does not replace
idempotent side effects inside the handler.

## Enable operations endpoints only when protected

The starter supplies the REST integration. Add `mohs-ui` for the dashboard, then opt in:

```yaml
mohs:
  api:
    enabled: true
```

Both are served by the host application and provide no authentication or authorization themselves.
Put `/api/mohs/**`, `/mohs-ui` and `/mohs-ui/**` behind the host security configuration. Continue
with the [security guide](../08-security/security-overview.md),
[configuration reference](../07-configuration/configuration-reference.md) and
[dashboard guide](../13-operations/dashboard.md).

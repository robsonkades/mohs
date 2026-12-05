# Attempt-start expansion

This pre-release expansion follows [business metadata](job-metadata-expansion.md). Fresh installations
use the canonical schema. The installer does not upgrade existing tables.

1. Stop/drain every worker and application writer; take and verify the deployment's backup.
2. Check that the business-metadata expansion is present and none of the six columns below exist.
3. Apply exactly the script for the database in
   `mohs-store-jdbc/src/main/resources/schema-changes/attempt-start/`.
4. Start the new application and verify a new execution's start, its completion and the job snapshot.

The scripts add three nullable fields to `mohs_execution` (`started_at`, `started_attempt`,
`started_claim_token`) and three to `mohs_job_definitions` (`last_execution_id`,
`last_started_attempt`, `last_started_at`). There is no backfill: acquisition and legacy completion
timings do not prove that the interceptor chain was admitted. Null means no recorded start, including
older rows; it does not mean that the job has never run.

For application rollback, retain these nullable columns. Old explicit projections and updates work
with them. Old workers do not record starts, so the snapshot can become stale during rollback.
Do not mix worker versions. After a partially applied script, inspect the schema and apply only the
missing statements, or restore the verified backup. Re-running the canonical installer does not repair
an older layout. Do not drop populated columns to roll back application code.

`AttemptStartJdbcTest` rehearses the expansion with populated, acquired work on H2, PostgreSQL,
MySQL and SQL Server, preserving the work record, accepting old writes, reinstalling the canonical
schema, and continuing through start/completion. This is not a production restore or DDL-duration test.

# Recorded-start semantics

The runner has left its queue, found the handler, decoded its input and passed the local pre-start
cancellation gate. A separate bounded transaction then locks session → job → work, checks the exact
node/token/attempt/job tuple and active database session, and checks persisted cancellation. Only the
winner records the execution start and job snapshot atomically. The transaction ends before application
code and before the interrupt/timeout window. Store failures propagate; they do not become handler failures.

The marker means durable admission to the interceptor chain. A process can still crash between commit
and the first instruction; it is not proof of a side effect or exactly-once invocation. Cancellation
which wins the database gate records no start. Cancellation arriving after admission remains cooperative;
an interrupt is deferred until the handler window so JDBC is not interrupted. Missing handlers, decoding
failures, runner rejection, pre-start signals and revoked ownership record no start.

The timestamp uses the configured worker clock at microsecond precision. Application-time mode needs
synchronized hosts; database-time mode uses Mohs's synchronized clock. Session validity is always checked
against a fresh database observation. The latest job start is the maximum `(startedAt, executionId)`;
equal instants use the ID as a deterministic tiebreaker. A newer observed start of an older execution ID
(including manual retry) replaces it. Clock rollback can therefore leave an earlier observation as the maximum.

`Execution.lastStartedAttempt` (also on REST list/detail) survives completion and retry queueing; while
a new attempt waits it can refer to a preceding attempt. `lastAttempt` still means latest **completed**
attempt, with its existing legacy timing. `firedAt` still means current claim acquisition, not handler start.
None of these fields is synthesized from another.

`JobSnapshot.lastExecution` / REST `lastExecution` contains execution ID, attempt number and start time.
It is persisted with the job, so list/detail use one query without joining or scanning execution history.
Pause, reschedule, metadata updates and restart preserve it. Retention may delete the execution detail
while the job snapshot remains; clients must handle a missing detail. No new index is required: start
writes and locks use existing primary keys. Each admitted attempt now pays one additional transaction.

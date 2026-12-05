# Execution context expansion

This pre-release expansion follows [attempt-start](attempt-start-expansion.md). Fresh installations
use the canonical schema; reapplying that installer does not upgrade an existing layout.

Stop and drain all workers and application writers. Verify a backup of the existing database and
check that the attempt-start columns exist. Apply the matching script in
`mohs-store-jdbc/src/main/resources/schema-changes/execution-context/` before starting this binary.
The three new nullable columns are `mohs_execution.started_runner`, `started_node_id` and
`started_context_token`. No index or backfill is added. Neither the current job configuration nor
the last completion's node proves which runner/node admitted an older attempt.

After a partial DDL execution, inspect the three columns and run only the missing statements. The
scripts intentionally fail on duplicate columns. A partially expanded schema cannot serve the new
read projection. Keep writers stopped until all columns have the canonical type/nullability.
SQL Server uses NVARCHAR with binary collation, MySQL ASCII with binary collation for these
technical identifiers; runner names follow the existing ASCII technical-key contract.

To return to the preceding binary, stop/drain again and retain the nullable columns. Its explicit
projections ignore them. An older writer can change admission without updating the new fields:
the separate context token then stops runner/node from being attributed to that later admission.
They become unknown until a new writer records them. This is not a rolling-upgrade contract.
Do not drop populated columns or restore a backup over newly accepted work without reconciling
execution IDs and external job effects.

The expansion test exercises a completed failure and acquired work, interruption after one column,
forward completion of the expansion, restart and a new admission in each database. It preserves
existing starts/results and leaves historical runner/node unknown. Production backup/restore,
large-table DDL duration and lock impact remain deployment rehearsals, not claims made by that test.

## Read contract

`Execution.context` and REST list/detail `context` expose:

- `jobName`: the **current** display name, joined by job key in the same bounded query, not a
  historical business-name snapshot.
- `activeAttemptNumber`: the queued/leased attempt; null for terminal executions.
- `nextAttemptAt`: a queued retry's eligibility, including elapsed eligibility while it awaits a
  runner. This time is never presented as an actual start.
- `finishedAt`: the execution's terminal instant, including cancellation between attempts.
- `lastFinishedAttempt`: number, finish and outcome without error text or legacy start timing.
- `attemptStartRecorded`: true only when `lastStartedAttempt` matches the active lease or latest
  completion by **both** number and acquisition token. A queued retry does not inherit that match.
- `startedRunner`/`startedNodeId`: context of `lastStartedAttempt`, which may belong to a previous
  attempt. Consumers must apply the match before assigning these values to the displayed attempt.

The existing `lastStartedAttempt`, `lastAttempt` and `firedAt` meanings remain unchanged. Lists still
omit completed-attempt diagnostics. Durations use a matched admission and completion of the same
attempt; unknown starts and negative clock intervals produce an unavailable duration. Running
attempts without a result show no final duration. Previous public record constructors remain
available and set the richer context to null. External stores may return that unknown.

Runner/node are recorded in the existing admission transaction under its session/ownership fence.
Duplicate admission returns the original observation without replacing runner/node. Admission is
still not proof that the handler ran: the process can stop between commit and invocation.

# Claim and dispatch

The coordinator reads a keyset page of up to 128 visible job identities per shard, then bulk-loads those policies. It advances past excluded pages, so a large closed-window prefix cannot monopolize candidate selection. A nonempty positive job-key filter reaches the claim transaction; the engine never uses the store's explicitly unrestricted empty filter.

The claim locks the process session, observes database time and locks candidate jobs in canonical order. After locking the definitions, it queries current grant counts only for active jobs with a positive concurrency cap. A zero cap allows any number of grants for that job, subject to the worker's available capacity. A fresh observation after admission locks validates the session again and supplies claimed_at. The caller's horizon can restrict eligibility but cannot move it beyond database time.

The work row changes atomically from READY to LEASED. PostgreSQL uses a picked CTE and UPDATE RETURNING; SQL Server uses UPDATE OUTPUT; MySQL/H2 use a locking pick and guarded UPDATE in the same READ_COMMITTED transaction. There is no queue-delete/lease-insert transition. See the [dialects](../06-data/dialects.md) for actual differences and [transactions](../04-engineering/transactions.md) for lock order.

The returned grant contains identity, policy key, attempt, priority and token. Input snapshots are read in bounded groups. Dispatcher selects the local executable and runner, reconstructs the input with InputCodec and invokes user code after the database transaction has ended.

## Resource admission

| Rule | Authority | Deferral |
|---|---|---|
| Session active | Database session lock and fresh clock | No claim |
| Job active and positive concurrency cap | Canonically ordered job locks and grant count | No grant beyond headroom |
| Named execution window | Local predicate before and after claim | Fenced READY transition, same attempt |
| Shared rate bucket | Database-time full-state CAS | Excess group members return READY, same attempt |
| Runner / process dispatch capacity | Local permits and tracked tasks | Bounded submission; failure follows explicit dispatch path |

Window and availability checks are cached per resource within their admission phase. Post-claim charging groups jobs sharing a rate name. A successful charge authorizes that group; unknown or failed charge does not dispatch. Charged tokens are not refunded after a later failure, since the outcome may be uncertain. A cap bounds authorized grants; stale handlers outside that authority may still be performing external effects.

## Progress and ordering

Priority, visibility and execution ID order the selected candidate set. Pages and shard rotation do not provide global FIFO or global priority. Repeatedly closed windows and exhausted rates can defer work indefinitely. Retired definitions cannot acquire more work; a grant already acquired may finish against its snapshot.

One TTL/4 monotonic budget covers the entire round, with a rotating stage cursor. SQL deadlines are separate and cannot interrupt every pool/driver operation precisely at a checkpoint. max-poll-interval bounds sleep, not queue or dispatch latency.

After a complete lap leaves claim capacity unused, the built-in JDBC dialects sample up to 64 visible READY entries across the worker's shards. A shorter sample identifies every shard with visible work at the time of the query. The worker visits those shards in its usual rotation on the same tick. A full sample or a failed query leaves all owned shards eligible, so a backlog on one shard cannot hide another shard. The limit bounds the number of entries returned. A large queue of future jobs can still increase index reads while the database checks visibility.

Candidate pagination bounds returned policy metadata. DISTINCT over a deep backlog can still inspect many index entries. Use actual plans and arrival/backlog measurements before claiming bounded database work or capacity.

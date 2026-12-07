# Schema installation

Mohs has not released a schema upgrade contract. The first release uses one canonical installer per supported database. Install into an empty application-owned database or schema before starting workers.

| Database | Installer |
| --- | --- |
| PostgreSQL | [schema-postgresql.sql](../../mohs-store-jdbc/src/main/resources/schema-postgresql.sql) |
| MySQL | [schema-mysql.sql](../../mohs-store-jdbc/src/main/resources/schema-mysql.sql) |
| SQL Server | [schema-sqlserver.sql](../../mohs-store-jdbc/src/main/resources/schema-sqlserver.sql) |
| H2 | [schema-h2.sql](../../mohs-store-jdbc/src/main/resources/schema-h2.sql) |

The installers can be applied again to an already matching schema without dropping data. They are not diff engines: applying a current installer to a different pre-release layout does not upgrade it. Mohs ships no V1–V15 chain, backfill, dual-write, compatibility views or automatic conversion of development databases.

The optional job metadata change has a narrowly scoped [manual expansion recipe](job-metadata-expansion.md) for the immediately preceding pre-release layout. It is never applied automatically.

If an existing development database contains data that matters, retain a backup and plan an explicit export/recreation for that data. The refactoring and tests do not erase application databases. Disposable test containers install the canonical definitions directly.

The application owns credentials, database creation and startup ordering. SQL Server requires READ_COMMITTED_SNAPSHOT ON; startup verifies that requirement and does not alter it silently. H2 installs the `mohs_clock_now` alias supplied by the JDBC module so session expiry uses a fresh wall clock rather than transaction-start time. See [type contracts](type-contract.md) and [transactions](../04-engineering/transactions.md).

`SchemaInstallerTest` installs each database, creates a real session, reapplies the installer and compares columns, primary keys, nullability and indexes while verifying that the session survives. Protocol and round-trip tests validate the behavior of the resulting schema. Use the [benchmark guide](../10-performance/benchmarks.md) to collect evidence for the current schema; removed historical experiment reports are not included.


The optional [attempt-start expansion](attempt-start-expansion.md) adds durable admission and latest-job-start snapshots after the business-metadata expansion. Existing timestamps are not backfilled.

The subsequent [execution-context expansion](execution-context-expansion.md) records the admitted
runner/node and their attribution token. Apply all three nullable columns before starting the new
read projection. Old or mismatched historical context remains unknown.

The activity-history expansion follows execution context. Drain all writers
and housekeeping workers, take a backup, then run the matching script for
[H2](../../mohs-store-jdbc/src/main/resources/schema-changes/activity-history/h2.sql),
[PostgreSQL](../../mohs-store-jdbc/src/main/resources/schema-changes/activity-history/postgresql.sql),
[MySQL](../../mohs-store-jdbc/src/main/resources/schema-changes/activity-history/mysql.sql) or
[SQL Server](../../mohs-store-jdbc/src/main/resources/schema-changes/activity-history/sqlserver.sql).
The script can be rerun after interruption. Verify one row with singleton_id 1
and a UTC covered_since in mohs_history_coverage before starting the new workers.
The initial watermark is installation time. Earlier retained rows contribute
observations with partial coverage. Each history sweep advances the watermark
to at least its cutoff before deleting any eligible rows. An interrupted sweep
can therefore report conservative coverage.

For a rollback, retain the table. If any older worker ran housekeeping, or any
out-of-band history deletion occurred, drain writers before upgrading again,
delete the singleton row and rerun the matching expansion to establish a new
coverage boundary. For complete 24-hour windows, configure all workers to keep
at least 24 hours of execution history (or retain the default unlimited history)
and allow a day to elapse from installation or the last coverage reset.

### Cluster capacity

Before starting upgraded workers, add the nullable `mohs_nodes.capacity_snapshot` column
using the matching [database script](../../mohs-store-jdbc/src/main/resources/schema-changes/cluster-capacity).
Apply the MySQL script once. Existing workers can keep serving traffic during a rolling upgrade.
Their readings remain unavailable until upgraded workers register. The heartbeat writes the snapshot
in the same transaction as its session lease. Older binaries can run again with the column in place.

# Optional job metadata expansion

This is a narrowly scoped, operator-run recipe for the immediately preceding pre-release schema,
not an automatic migration chain. Fresh databases use the canonical installers, which already
include nullable `description` (2000) and `owner` (255). No new index or backfill is required.

1. Confirm that the existing layout matches the preceding revision and both columns are absent.
   If either is already present, inspect its type and length; do not blindly reapply the script.
2. Stop writers and workers and take a database-native backup. Verify restoration on a separate
   database before applying changes to data that matters.
3. Apply the corresponding packaged SQL once: [H2](../../mohs-store-jdbc/src/main/resources/schema-changes/job-metadata/h2.sql),
   [PostgreSQL](../../mohs-store-jdbc/src/main/resources/schema-changes/job-metadata/postgresql.sql),
   [MySQL](../../mohs-store-jdbc/src/main/resources/schema-changes/job-metadata/mysql.sql), or
   [SQL Server](../../mohs-store-jdbc/src/main/resources/schema-changes/job-metadata/sqlserver.sql).
   DDL locking and transactional behavior differ across databases; reserve a maintenance window.
4. Verify unchanged row counts, pause states, schedule revisions and next fire times. Existing rows
   have null metadata until a declaration or recurrence update writes values.
5. Start the new application, check list/detail responses and resume workers.

If application rollback is needed, retain the two nullable columns. The preceding SQL uses explicit
projections and accepts the extra columns; dropping them would discard metadata and is unnecessary.
Do not run old and new registrars concurrently: an older declaration cannot maintain new metadata.
For a partial DDL failure, inspect which column exists and finish only the missing statement, or restore
the verified backup. Running the canonical installer does not repair an older layout.

`JobMetadataJdbcTest` rehearses expansion of populated rows, the preceding read/write projection,
new round trips and installer reapplication on all four disposable databases. It does not certify a
production backup/restore procedure, a large-table maintenance duration, or mixed-version deployment.

-- After attempt-start expansion. Stop/drain all nodes first; no historical backfill.
ALTER TABLE mohs_execution ADD started_runner NVARCHAR(255) COLLATE Latin1_General_100_BIN2;
ALTER TABLE mohs_execution ADD started_node_id NVARCHAR(36) COLLATE Latin1_General_100_BIN2;
ALTER TABLE mohs_execution ADD started_context_token NVARCHAR(36) COLLATE Latin1_General_100_BIN2;

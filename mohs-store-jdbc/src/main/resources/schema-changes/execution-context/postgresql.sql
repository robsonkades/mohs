-- After attempt-start expansion. Stop/drain all nodes first; no historical backfill.
ALTER TABLE mohs_execution ADD COLUMN started_runner VARCHAR(255) COLLATE "C";
ALTER TABLE mohs_execution ADD COLUMN started_node_id VARCHAR(36);
ALTER TABLE mohs_execution ADD COLUMN started_context_token VARCHAR(36);

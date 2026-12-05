-- Opt-in expansion after the business-metadata expansion. Existing timings are NOT backfilled.
ALTER TABLE mohs_job_definitions ADD last_execution_id NVARCHAR(36) COLLATE Latin1_General_100_BIN2;
ALTER TABLE mohs_job_definitions ADD last_started_attempt INT;
ALTER TABLE mohs_job_definitions ADD last_started_at DATETIME2(6);
ALTER TABLE mohs_execution ADD started_at DATETIME2(6);
ALTER TABLE mohs_execution ADD started_attempt INT;
ALTER TABLE mohs_execution ADD started_claim_token NVARCHAR(36) COLLATE Latin1_General_100_BIN2;

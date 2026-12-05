-- Opt-in expansion after the business-metadata expansion. Existing timings are NOT backfilled.
ALTER TABLE mohs_job_definitions ADD last_execution_id VARCHAR(36);
ALTER TABLE mohs_job_definitions ADD last_started_attempt INT;
ALTER TABLE mohs_job_definitions ADD last_started_at TIMESTAMP(6);
ALTER TABLE mohs_execution ADD started_at TIMESTAMP(6);
ALTER TABLE mohs_execution ADD started_attempt INT;
ALTER TABLE mohs_execution ADD started_claim_token VARCHAR(36);

-- Explicit, one-time expansion of the immediately preceding pre-release schema.
-- Stop application writers and take a verified backup first. Not run by schema initialization.
-- Rollback the application with these nullable columns retained; do not drop populated columns.
ALTER TABLE mohs_job_definitions ADD COLUMN description VARCHAR(2000) NULL;
ALTER TABLE mohs_job_definitions ADD COLUMN owner VARCHAR(255) NULL;

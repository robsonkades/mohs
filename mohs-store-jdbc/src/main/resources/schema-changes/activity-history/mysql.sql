CREATE TABLE IF NOT EXISTS mohs_history_coverage (
    singleton_id INT PRIMARY KEY CHECK (singleton_id = 1),
    covered_since DATETIME(6) NOT NULL
) DEFAULT CHARACTER SET utf8mb4;

INSERT INTO mohs_history_coverage (singleton_id, covered_since)
SELECT 1, UTC_TIMESTAMP(6)
WHERE NOT EXISTS (SELECT 1 FROM mohs_history_coverage WHERE singleton_id = 1);

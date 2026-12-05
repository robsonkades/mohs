CREATE TABLE IF NOT EXISTS mohs_history_coverage (
    singleton_id INT PRIMARY KEY CHECK (singleton_id = 1),
    covered_since TIMESTAMP(6) NOT NULL
);

INSERT INTO mohs_history_coverage (singleton_id, covered_since)
SELECT 1, CAST(FORMATDATETIME(CURRENT_TIMESTAMP, 'yyyy-MM-dd HH:mm:ss.SSSSSS', 'en', 'UTC') AS TIMESTAMP(6))
WHERE NOT EXISTS (SELECT 1 FROM mohs_history_coverage WHERE singleton_id = 1);

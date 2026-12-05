IF OBJECT_ID('mohs_history_coverage', 'U') IS NULL
CREATE TABLE mohs_history_coverage (
    singleton_id INT PRIMARY KEY CHECK (singleton_id = 1),
    covered_since DATETIME2(6) NOT NULL
);

INSERT INTO mohs_history_coverage (singleton_id, covered_since)
SELECT 1, SYSUTCDATETIME()
WHERE NOT EXISTS (SELECT 1 FROM mohs_history_coverage WHERE singleton_id = 1);

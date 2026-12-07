IF COL_LENGTH('mohs_nodes', 'capacity_snapshot') IS NULL
    ALTER TABLE mohs_nodes ADD capacity_snapshot NVARCHAR(MAX) NULL;

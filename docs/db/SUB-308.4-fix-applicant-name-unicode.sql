-- SUB-308.4 - BUG-001
-- Fix Vietnamese Unicode support for applicant name.
-- Run on the target SQL Server database before starting
-- the updated backend with schema validation enabled.

IF EXISTS (
    SELECT 1
    FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA = 'dbo'
      AND TABLE_NAME = 'applications'
      AND COLUMN_NAME = 'applicant_name'
      AND DATA_TYPE = 'varchar'
)
BEGIN
    ALTER TABLE dbo.applications
    ALTER COLUMN applicant_name NVARCHAR(200) NOT NULL;
END;
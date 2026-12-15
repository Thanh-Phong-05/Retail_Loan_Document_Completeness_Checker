-- Migrate remaining Vietnamese text columns in SQL Server from VARCHAR to NVARCHAR
-- so Vietnamese diacritics (reason, missing_period, matched_keywords, file_name, etc.)
-- are preserved instead of turning into '?'.

ALTER TABLE dbo.completeness_results ALTER COLUMN reason NVARCHAR(500) NULL;
ALTER TABLE dbo.completeness_results ALTER COLUMN missing_period NVARCHAR(100) NULL;
ALTER TABLE dbo.completeness_results ALTER COLUMN matched_keywords NVARCHAR(2000) NULL;

ALTER TABLE dbo.document_files ALTER COLUMN file_name NVARCHAR(255) NOT NULL;
ALTER TABLE dbo.document_files ALTER COLUMN missing_period NVARCHAR(255) NULL;
ALTER TABLE dbo.document_files ALTER COLUMN storage_path NVARCHAR(500) NOT NULL;

ALTER TABLE dbo.confirm_operations ALTER COLUMN last_error NVARCHAR(200) NULL;

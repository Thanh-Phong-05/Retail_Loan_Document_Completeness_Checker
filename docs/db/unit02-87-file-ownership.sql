-- Additive SQL Server migration. Run with sqlcmd -b -v ExpectedDatabase="<reviewed target>".
-- Historical rows remain NULL. Do not infer ownership from applicant_name or request headers.
:On Error exit
SET NOCOUNT ON;
SET XACT_ABORT ON;
SET LOCK_TIMEOUT 10000;
IF DB_NAME() <> N'$(ExpectedDatabase)' THROW 51287, 'Wrong ownership migration database', 1;
IF @@TRANCOUNT <> 0 THROW 51287, 'Unexpected ambient transaction', 1;
IF OBJECT_ID(N'dbo.applications', N'U') IS NULL THROW 51287, 'Missing applications prerequisite', 1;
BEGIN TRANSACTION;
IF COL_LENGTH(N'dbo.applications', N'owner_subject') IS NULL
    ALTER TABLE dbo.applications ADD owner_subject nvarchar(200) COLLATE Latin1_General_100_BIN2 NULL;
ELSE IF NOT EXISTS (
    SELECT 1 FROM sys.columns c JOIN sys.types t ON t.user_type_id=c.user_type_id
    WHERE c.object_id=OBJECT_ID(N'dbo.applications') AND c.name=N'owner_subject'
      AND t.name=N'nvarchar' AND c.max_length=400 AND c.is_nullable=1
      AND c.collation_name=N'Latin1_General_100_BIN2')
    THROW 51287, 'Existing owner_subject has an incompatible definition', 1;
COMMIT TRANSACTION;
PRINT 'UNIT02_87_OWNER_MIGRATION_COMMITTED';

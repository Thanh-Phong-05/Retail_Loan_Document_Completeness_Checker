-- SQL Server. Historical versions remain unbound. Never backfill from today's configuration.
SET XACT_ABORT ON;
BEGIN TRANSACTION;
DECLARE @versions int = COALESCE(OBJECT_ID(N'dbo.dossier_versions', N'U'),
                                 OBJECT_ID(N'dbo.DossierVersions', N'U'));
IF @versions IS NULL THROW 50003, 'Missing dossier version table', 1;
IF NOT EXISTS (SELECT 1 FROM sys.columns WHERE object_id=@versions AND name=N'evidence_policy')
BEGIN
    DECLARE @policyStatement nvarchar(max) = N'ALTER TABLE dbo.' + QUOTENAME(OBJECT_NAME(@versions))
        + N' ADD evidence_policy varchar(512) NULL;';
    EXEC sys.sp_executesql @policyStatement;
END;
IF NOT EXISTS (SELECT 1 FROM sys.columns WHERE object_id=@versions AND name=N'evidence_policy'
               AND system_type_id=TYPE_ID(N'varchar') AND max_length>=512 AND is_nullable=1)
    THROW 50004, 'Expected nullable varchar(512) for evidence_policy', 1;

DECLARE @docs int = COALESCE(OBJECT_ID(N'dbo.document_files', N'U'),
                               OBJECT_ID(N'dbo.DocumentFiles', N'U'));
IF @docs IS NULL THROW 50001, 'Missing document table', 1;
IF NOT EXISTS (SELECT 1 FROM sys.columns WHERE object_id=@docs AND name=N'reviewer_page_anchor')
BEGIN
    DECLARE @statement nvarchar(max) = N'ALTER TABLE dbo.' + QUOTENAME(OBJECT_NAME(@docs))
        + N' ADD reviewer_page_anchor int NULL;';
    EXEC sys.sp_executesql @statement;
END;
IF NOT EXISTS (SELECT 1 FROM sys.columns WHERE object_id=@docs AND name=N'reviewer_page_anchor'
               AND system_type_id=TYPE_ID(N'int') AND is_nullable=1)
    THROW 50002, 'Expected nullable int for reviewer_page_anchor', 1;
IF COL_LENGTH(N'dbo.' + OBJECT_NAME(@docs), 'review_audit_id') IS NULL
BEGIN
    SET @statement = N'ALTER TABLE dbo.' + QUOTENAME(OBJECT_NAME(@docs))
        + N' ADD review_audit_id varchar(50) NULL;';
    EXEC sys.sp_executesql @statement;
END;
IF NOT EXISTS (SELECT 1 FROM sys.columns WHERE object_id=@docs AND name=N'review_audit_id'
               AND system_type_id=TYPE_ID(N'varchar') AND max_length>=50 AND is_nullable=1)
    THROW 50005, 'Expected nullable varchar(50) for review_audit_id', 1;
COMMIT TRANSACTION;

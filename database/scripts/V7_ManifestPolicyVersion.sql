-- Preserve historical snapshots. No value is inferred for uploads or legacy imports.
SET XACT_ABORT ON;
BEGIN TRANSACTION;
DECLARE @versions int = COALESCE(OBJECT_ID(N'dbo.dossier_versions', N'U'),
                                 OBJECT_ID(N'dbo.DossierVersions', N'U'));
IF @versions IS NULL THROW 50003, 'Missing dossier version table', 1;
IF NOT EXISTS (SELECT 1 FROM sys.columns WHERE object_id=@versions AND name=N'manifest_policy_version_hash')
BEGIN
    DECLARE @addColumn nvarchar(max) = N'ALTER TABLE dbo.' + QUOTENAME(OBJECT_NAME(@versions))
        + N' ADD manifest_policy_version_hash varchar(64) NULL;';
    EXEC sys.sp_executesql @addColumn;
END;
IF NOT EXISTS (SELECT 1 FROM sys.columns WHERE object_id=@versions AND name=N'manifest_policy_version_hash'
               AND system_type_id=TYPE_ID(N'varchar') AND max_length=64 AND is_nullable=1)
    THROW 50007, 'Expected nullable varchar(64) for manifest_policy_version_hash', 1;
COMMIT TRANSACTION;

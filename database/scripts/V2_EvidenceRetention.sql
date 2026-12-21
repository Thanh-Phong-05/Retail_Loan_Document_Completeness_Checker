-- SQL Server. Apply before deploying the new entities. No classification is inferred for old rows.
SET XACT_ABORT ON;
DECLARE @versions sysname = CASE
    WHEN OBJECT_ID(N'dbo.dossier_versions', N'U') IS NOT NULL AND OBJECT_ID(N'dbo.DossierVersions', N'U') IS NULL THEN N'dbo.dossier_versions'
    WHEN OBJECT_ID(N'dbo.DossierVersions', N'U') IS NOT NULL AND OBJECT_ID(N'dbo.dossier_versions', N'U') IS NULL THEN N'dbo.DossierVersions'
END;
IF @versions IS NULL THROW 51010, 'Expected exactly one visible dbo table: dossier_versions or DossierVersions.', 1;
DECLARE @audit sysname = CASE
    WHEN OBJECT_ID(N'dbo.audit_logs', N'U') IS NOT NULL AND OBJECT_ID(N'dbo.AuditLogs', N'U') IS NULL THEN N'dbo.audit_logs'
    WHEN OBJECT_ID(N'dbo.AuditLogs', N'U') IS NOT NULL AND OBJECT_ID(N'dbo.audit_logs', N'U') IS NULL THEN N'dbo.AuditLogs'
END;
IF @audit IS NULL THROW 51010, 'Expected exactly one visible dbo table: audit_logs or AuditLogs.', 1;

BEGIN TRANSACTION;
IF COL_LENGTH(@versions, 'retention_class') IS NULL
    EXEC (N'ALTER TABLE ' + @versions + N' ADD retention_class varchar(50) NULL');
IF COL_LENGTH(@versions, 'deletion_or_hold_state') IS NULL
    EXEC (N'ALTER TABLE ' + @versions + N' ADD deletion_or_hold_state varchar(24) NULL');
IF COL_LENGTH(@audit, 'retention_class') IS NULL
    EXEC (N'ALTER TABLE ' + @audit + N' ADD retention_class varchar(50) NULL');
IF COL_LENGTH(@audit, 'deletion_or_hold_state') IS NULL
    EXEC (N'ALTER TABLE ' + @audit + N' ADD deletion_or_hold_state varchar(24) NULL');
IF COL_LENGTH(@audit, 'export_id') IS NULL
    EXEC (N'ALTER TABLE ' + @audit + N' ADD export_id varchar(50) NULL');
COMMIT TRANSACTION;

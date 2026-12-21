-- SQL Server, metadata only. No defaults are changed. Run with sqlcmd -b on the selected database.
SET NOCOUNT ON;
DECLARE @audit sysname = CASE
    WHEN OBJECT_ID(N'dbo.audit_logs', N'U') IS NOT NULL AND OBJECT_ID(N'dbo.AuditLogs', N'U') IS NULL THEN N'dbo.audit_logs'
    WHEN OBJECT_ID(N'dbo.AuditLogs', N'U') IS NOT NULL AND OBJECT_ID(N'dbo.audit_logs', N'U') IS NULL THEN N'dbo.AuditLogs'
END;
IF @audit IS NULL THROW 51010, 'Expected exactly one visible dbo table: audit_logs or AuditLogs.', 1;
DECLARE @versions sysname = CASE
    WHEN OBJECT_ID(N'dbo.dossier_versions', N'U') IS NOT NULL AND OBJECT_ID(N'dbo.DossierVersions', N'U') IS NULL THEN N'dbo.dossier_versions'
    WHEN OBJECT_ID(N'dbo.DossierVersions', N'U') IS NOT NULL AND OBJECT_ID(N'dbo.dossier_versions', N'U') IS NULL THEN N'dbo.DossierVersions'
END;
IF @versions IS NULL THROW 51010, 'Expected exactly one visible dbo table: dossier_versions or DossierVersions.', 1;

DECLARE @expected TABLE (tab sysname, col sysname, kind sysname, bytes int, nullable bit, stage varchar(8));
INSERT @expected VALUES
(@audit, 'audit_log_id', 'varchar', 50, 0, 'base'),
(@audit, 'application_id', 'varchar', 50, 0, 'base'),
(@audit, 'action', 'varchar', 100, 0, 'base'),
(@audit, 'created_at', 'datetime2', 0, 0, 'base'),
(@audit, 'details', 'nvarchar', 2000, 1, 'base'),
(@versions, 'application_id', 'varchar', 50, 0, 'base'),
(@versions, 'dossier_version_id', 'varchar', 50, 0, 'base'),
(@versions, 'version_number', 'int', 4, 0, 'base'),
(@versions, 'created_at', 'datetime2', 0, 0, 'base'),
(@audit, 'retention_class', 'varchar', 50, 1, 'V2'),
(@audit, 'deletion_or_hold_state', 'varchar', 24, 1, 'V2'),
(@versions, 'retention_class', 'varchar', 50, 1, 'V2'),
(@versions, 'deletion_or_hold_state', 'varchar', 24, 1, 'V2'),
(@audit, 'export_id', 'varchar', 50, 1, 'V2'),
(@versions, 'intake_inventory', 'varchar', 4000, 1, 'V3'),
(@versions, 'upload_request_id', 'varchar', 32, 1, 'V4');
DECLARE @observed TABLE (tab sysname, col sysname, stage varchar(8), kind sysname NULL, bytes int, nullable bit, result varchar(12));
INSERT @observed
SELECT x.tab, x.col, x.stage, TYPE_NAME(c.user_type_id), c.max_length, c.is_nullable,
  CASE WHEN c.name IS NULL AND x.stage<>'base' THEN 'PENDING'
       WHEN c.name IS NULL OR (TYPE_NAME(c.user_type_id)<>x.kind
            AND NOT (x.col='created_at' AND TYPE_NAME(c.user_type_id)='datetimeoffset'))
         OR (x.bytes>0 AND c.max_length<>x.bytes) OR c.is_nullable<>x.nullable OR c.is_computed=1
       THEN 'REVIEW' ELSE 'MATCH' END
FROM @expected x LEFT JOIN sys.columns c
  ON c.object_id=OBJECT_ID(x.tab,'U') AND c.name=x.col;
SELECT DB_NAME() AS [database], * FROM @observed ORDER BY tab, stage, col;
IF EXISTS(SELECT 1 FROM @observed WHERE result='REVIEW')
  THROW 51001, 'Check permissions, table names and type differences before deployment.', 1;
DECLARE @obj int=OBJECT_ID(@versions,'U');
DECLARE @idx sysname='UX_DossierVersions_UploadRequest';
IF EXISTS(SELECT 1 FROM sys.indexes WHERE object_id=@obj AND name=@idx)
BEGIN
  IF NOT EXISTS (SELECT 1 FROM sys.indexes i WHERE i.object_id=@obj AND i.name=@idx
      AND i.is_unique=1 AND i.is_disabled=0 AND i.has_filter=1 AND i.ignore_dup_key=0
      AND INDEX_COL(@versions,i.index_id,1)='application_id'
      AND INDEX_COL(@versions,i.index_id,2)='upload_request_id'
      AND INDEX_COL(@versions,i.index_id,3) IS NULL
      AND LOWER(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(i.filter_definition,'[',''),']',''),'(',''),')',''),' ',''))='upload_request_idisnotnull')
    THROW 51002, 'Review conflicting upload index definition.', 1;
END
ELSE PRINT 'PENDING index UX_DossierVersions_UploadRequest';
IF EXISTS(SELECT 1 FROM @observed WHERE result='PENDING')
  PRINT 'PENDING additive columns. Apply approved migrations then repeat this check.';
ELSE IF EXISTS(SELECT 1 FROM sys.indexes WHERE object_id=@obj AND name=@idx)
  PRINT 'MATCH expected columns and filtered index';

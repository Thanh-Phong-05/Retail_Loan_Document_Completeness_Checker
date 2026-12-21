SET ANSI_NULLS ON;
SET ANSI_PADDING ON;
SET ANSI_WARNINGS ON;
SET ARITHABORT ON;
SET CONCAT_NULL_YIELDS_NULL ON;
SET QUOTED_IDENTIFIER ON;
SET NUMERIC_ROUNDABORT OFF;
-- Optional on legacy uploads. A retry key can only be committed once per dossier.
SET XACT_ABORT ON;
DECLARE @versions sysname = CASE
    WHEN OBJECT_ID(N'dbo.dossier_versions', N'U') IS NOT NULL AND OBJECT_ID(N'dbo.DossierVersions', N'U') IS NULL THEN N'dbo.dossier_versions'
    WHEN OBJECT_ID(N'dbo.DossierVersions', N'U') IS NOT NULL AND OBJECT_ID(N'dbo.dossier_versions', N'U') IS NULL THEN N'dbo.DossierVersions'
END;
IF @versions IS NULL THROW 51010, 'Expected exactly one visible dbo table: dossier_versions or DossierVersions.', 1;

BEGIN TRANSACTION;
IF COL_LENGTH(@versions, 'upload_request_id') IS NULL
    EXEC (N'ALTER TABLE ' + @versions + N' ADD upload_request_id varchar(32) NULL');
IF NOT EXISTS (SELECT 1 FROM sys.indexes
               WHERE object_id = OBJECT_ID(@versions)
                 AND name = 'UX_DossierVersions_UploadRequest')
    EXEC ('CREATE UNIQUE INDEX UX_DossierVersions_UploadRequest
           ON ' + @versions + '(application_id, upload_request_id)
           WHERE upload_request_id IS NOT NULL');
COMMIT TRANSACTION;

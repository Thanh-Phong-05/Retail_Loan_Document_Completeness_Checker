-- Nullable for pre-inventory versions. Only server-generated ASCII codes and IDs.
SET XACT_ABORT ON;
DECLARE @versions sysname = CASE
    WHEN OBJECT_ID(N'dbo.dossier_versions', N'U') IS NOT NULL AND OBJECT_ID(N'dbo.DossierVersions', N'U') IS NULL THEN N'dbo.dossier_versions'
    WHEN OBJECT_ID(N'dbo.DossierVersions', N'U') IS NOT NULL AND OBJECT_ID(N'dbo.dossier_versions', N'U') IS NULL THEN N'dbo.DossierVersions'
END;
IF @versions IS NULL THROW 51010, 'Expected exactly one visible dbo table: dossier_versions or DossierVersions.', 1;

BEGIN TRANSACTION;
IF COL_LENGTH(@versions, 'intake_inventory') IS NULL
    EXEC (N'ALTER TABLE ' + @versions + N' ADD intake_inventory varchar(4000) NULL');
COMMIT TRANSACTION;

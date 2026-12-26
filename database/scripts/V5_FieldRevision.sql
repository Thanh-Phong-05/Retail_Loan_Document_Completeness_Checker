-- SQL Server. Add before rolling out revision-aware writers. Existing decisions start at revision 1.
SET XACT_ABORT ON;
BEGIN TRANSACTION;
DECLARE @fields int = COALESCE(OBJECT_ID(N'dbo.extracted_field_verifications', N'U'),
                               OBJECT_ID(N'dbo.ExtractedFieldVerifications', N'U'));
IF @fields IS NULL THROW 50001, 'Missing extracted field table', 1;
IF NOT EXISTS (SELECT 1 FROM sys.columns WHERE object_id=@fields AND name=N'field_revision')
BEGIN
    DECLARE @statement nvarchar(max) = N'ALTER TABLE dbo.' + QUOTENAME(OBJECT_NAME(@fields))
        + N' ADD field_revision bigint NULL;';
    EXEC sys.sp_executesql @statement;
END;
IF NOT EXISTS (SELECT 1 FROM sys.columns WHERE object_id=@fields AND name=N'field_revision'
               AND system_type_id=TYPE_ID(N'bigint') AND is_nullable=1)
    THROW 50002, 'Expected nullable bigint for field_revision', 1;
COMMIT TRANSACTION;

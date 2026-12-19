-- Idempotent SQL Server migration for STALE v2.0 columns and CHECK constraints.
-- Supports both dbo.Applications and dbo.applications regardless of collation.
-- Note: CHECK constraint for stale_reason_code will be added once StaleReasonCode.java is confirmed.
SET XACT_ABORT ON;

DECLARE @tableId int = COALESCE(
    OBJECT_ID(N'dbo.Applications', N'U'),
    OBJECT_ID(N'dbo.applications', N'U')
);

IF @tableId IS NULL
BEGIN
    PRINT N'SKIPPED: Table dbo.Applications / dbo.applications does not exist. Run base schema first.';
END
ELSE
BEGIN
    DECLARE @tableName nvarchar(300) =
        QUOTENAME(OBJECT_SCHEMA_NAME(@tableId)) + N'.' + QUOTENAME(OBJECT_NAME(@tableId));
    DECLARE @sql nvarchar(max);

    -- 1) Add STALE columns if missing (matching Application.java)
    IF COL_LENGTH(@tableName, N'stale_reason_code') IS NULL
    BEGIN
        SET @sql = N'ALTER TABLE ' + @tableName + N' ADD stale_reason_code VARCHAR(50) NULL;';
        EXEC sp_executesql @sql;
    END;

    IF COL_LENGTH(@tableName, N'stale_reason_detail') IS NULL
    BEGIN
        SET @sql = N'ALTER TABLE ' + @tableName + N' ADD stale_reason_detail NVARCHAR(500) NULL;';
        EXEC sp_executesql @sql;
    END;

    IF COL_LENGTH(@tableName, N'stale_at') IS NULL
    BEGIN
        SET @sql = N'ALTER TABLE ' + @tableName + N' ADD stale_at DATETIME2(6) NULL;';
        EXEC sp_executesql @sql;
    END;

    IF COL_LENGTH(@tableName, N'affected_document_types') IS NULL
    BEGIN
        SET @sql = N'ALTER TABLE ' + @tableName + N' ADD affected_document_types VARCHAR(300) NULL;';
        EXEC sp_executesql @sql;
    END;

    IF COL_LENGTH(@tableName, N'reopen_required_confirmation') IS NULL
    BEGIN
        SET @sql = N'ALTER TABLE ' + @tableName + N' ADD reopen_required_confirmation BIT NULL;';
        EXEC sp_executesql @sql;
    END;

    -- 2) Drop ALL existing CHECK constraints on completeness_status that do not allow 'STALE'
    DECLARE @constraintName sysname;

    WHILE 1 = 1
    BEGIN
        SET @constraintName = NULL;
        SELECT TOP 1 @constraintName = cc.name
        FROM sys.check_constraints cc
        INNER JOIN sys.columns c
          ON cc.parent_object_id = c.object_id
         AND cc.parent_column_id = c.column_id
        WHERE cc.parent_object_id = @tableId
          AND c.name = N'completeness_status'
          AND cc.definition NOT LIKE N'%''STALE''%';

        IF @constraintName IS NULL
            BREAK;

        SET @sql = N'ALTER TABLE ' + @tableName + N' DROP CONSTRAINT ' + QUOTENAME(@constraintName) + N';';
        EXEC sp_executesql @sql;
    END;

    -- 3) Add canonical CHECK constraint if not already present
    IF NOT EXISTS (
        SELECT 1
        FROM sys.check_constraints cc
        WHERE cc.parent_object_id = @tableId
          AND cc.name = N'CK_Applications_CompletenessStatus_V2'
    )
    BEGIN
        SET @sql = N'ALTER TABLE ' + @tableName
            + N' WITH CHECK ADD CONSTRAINT CK_Applications_CompletenessStatus_V2'
            + N' CHECK (completeness_status IS NULL OR completeness_status IN ('
            + N'''INCOMPLETE'', ''REVIEW_NEEDED'', ''READY_FOR_CREDIT_REVIEW'', ''STALE'''
            + N'));';
        EXEC sp_executesql @sql;
    END;
END;
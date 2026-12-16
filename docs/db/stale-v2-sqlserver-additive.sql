-- Idempotent SQL Server migration for STALE v2.0 CHECK constraints.
-- Updates existing Hibernate-generated CHECK constraints on dbo.applications.completeness_status
-- so 'STALE' and the 5 canonical StaleReasonCode values are permitted.
SET XACT_ABORT ON;

DECLARE @constraintName sysname;

SELECT TOP 1 @constraintName = cc.name
FROM sys.check_constraints cc
JOIN sys.columns c
  ON cc.parent_object_id = c.object_id
 AND cc.parent_column_id = c.column_id
WHERE cc.parent_object_id = OBJECT_ID(N'dbo.applications')
  AND c.name = N'completeness_status'
  AND cc.definition NOT LIKE N'%STALE%';

IF @constraintName IS NOT NULL
BEGIN
    DECLARE @dropSql nvarchar(max) =
        N'ALTER TABLE dbo.applications DROP CONSTRAINT ' + QUOTENAME(@constraintName) + N';';
    EXEC sp_executesql @dropSql;

    ALTER TABLE dbo.applications WITH CHECK ADD CONSTRAINT CK_Applications_CompletenessStatus_V2
        CHECK (completeness_status IS NULL OR completeness_status IN (
            'INCOMPLETE', 'REVIEW_NEEDED', 'READY_FOR_CREDIT_REVIEW', 'STALE'
        ));
END;

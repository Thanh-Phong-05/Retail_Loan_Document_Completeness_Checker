/*
 * BANK-AI-07: Reset & Seed Demo Data (DEMO-01 -> DEMO-11)
 * Target: SQL Server (idempotent, scoped to DEMO-% records)
 * - Khớp đúng entity JPA (hỗ trợ cả bảng snake_case & PascalCase do script migration tạo).
 * - Xóa đủ 13 bảng con/cháu theo thứ tự FK trước khi xóa Applications (giữ nguyên app_users).
 * - Bỏ qua toàn bộ hồ sơ đang bị Legal Hold (deletion_or_hold_state = 'HOLD').
 */
SET ANSI_NULLS ON;
SET ANSI_PADDING ON;
SET ANSI_WARNINGS ON;
SET ARITHABORT ON;
SET CONCAT_NULL_YIELDS_NULL ON;
SET QUOTED_IDENTIFIER ON;
SET NUMERIC_ROUNDABORT OFF;
SET NOCOUNT ON;
SET XACT_ABORT ON;

BEGIN TRY
    BEGIN TRANSACTION;

    -- 1. Xác định đúng tên bảng đang tồn tại trong schema dbo (hỗ trợ cả snake_case & PascalCase)
    DECLARE @tAppsObj       int = COALESCE(OBJECT_ID(N'dbo.applications', N'U'), OBJECT_ID(N'dbo.Applications', N'U'));
    DECLARE @tVersionsObj   int = COALESCE(OBJECT_ID(N'dbo.dossier_versions', N'U'), OBJECT_ID(N'dbo.DossierVersions', N'U'));
    DECLARE @tDocsObj       int = COALESCE(OBJECT_ID(N'dbo.document_files', N'U'), OBJECT_ID(N'dbo.DocumentFiles', N'U'));
    DECLARE @tResultsObj    int = COALESCE(OBJECT_ID(N'dbo.completeness_results', N'U'), OBJECT_ID(N'dbo.CompletenessResults', N'U'));
    DECLARE @tAuditObj      int = COALESCE(OBJECT_ID(N'dbo.audit_logs', N'U'), OBJECT_ID(N'dbo.AuditLogs', N'U'));
    DECLARE @tDecObj        int = COALESCE(OBJECT_ID(N'dbo.decision_history', N'U'), OBJECT_ID(N'dbo.DecisionHistory', N'U'));
    DECLARE @tConfirmObj    int = COALESCE(OBJECT_ID(N'dbo.confirm_operations', N'U'), OBJECT_ID(N'dbo.ConfirmOperations', N'U'));
    DECLARE @tCorrObj       int = COALESCE(OBJECT_ID(N'dbo.workflow_correlations', N'U'), OBJECT_ID(N'dbo.WorkflowCorrelations', N'U'));
    DECLARE @tWorkerObj     int = COALESCE(OBJECT_ID(N'dbo.worker_execution_logs', N'U'), OBJECT_ID(N'dbo.WorkerExecutionLogs', N'U'));
    DECLARE @tFieldsObj     int = COALESCE(OBJECT_ID(N'dbo.extracted_field_verifications', N'U'), OBJECT_ID(N'dbo.ExtractedFieldVerifications', N'U'));
    DECLARE @tSnapObj       int = COALESCE(OBJECT_ID(N'dbo.dossier_snapshots', N'U'), OBJECT_ID(N'dbo.DossierSnapshots', N'U'));
    DECLARE @tExcReqObj     int = COALESCE(OBJECT_ID(N'dbo.exception_requests', N'U'), OBJECT_ID(N'dbo.ExceptionRequests', N'U'));
    DECLARE @tDossierExcObj int = OBJECT_ID(N'dbo.dossier_exceptions', N'U');
    DECLARE @tDossierDecObj int = COALESCE(OBJECT_ID(N'dbo.dossier_decision_history', N'U'), OBJECT_ID(N'dbo.DossierDecisionHistory', N'U'));

    IF @tAppsObj IS NULL
        THROW 51001, 'Khong tim thay bang Applications trong schema dbo.', 1;

    DECLARE @tApps       nvarchar(300) = QUOTENAME(OBJECT_SCHEMA_NAME(@tAppsObj))       + N'.' + QUOTENAME(OBJECT_NAME(@tAppsObj));
    DECLARE @tVersions   nvarchar(300) = CASE WHEN @tVersionsObj   IS NOT NULL THEN QUOTENAME(OBJECT_SCHEMA_NAME(@tVersionsObj))   + N'.' + QUOTENAME(OBJECT_NAME(@tVersionsObj))   END;
    DECLARE @tDocs       nvarchar(300) = CASE WHEN @tDocsObj       IS NOT NULL THEN QUOTENAME(OBJECT_SCHEMA_NAME(@tDocsObj))       + N'.' + QUOTENAME(OBJECT_NAME(@tDocsObj))       END;
    DECLARE @tResults    nvarchar(300) = CASE WHEN @tResultsObj    IS NOT NULL THEN QUOTENAME(OBJECT_SCHEMA_NAME(@tResultsObj))    + N'.' + QUOTENAME(OBJECT_NAME(@tResultsObj))    END;
    DECLARE @tAudit      nvarchar(300) = CASE WHEN @tAuditObj      IS NOT NULL THEN QUOTENAME(OBJECT_SCHEMA_NAME(@tAuditObj))      + N'.' + QUOTENAME(OBJECT_NAME(@tAuditObj))      END;
    DECLARE @tDec        nvarchar(300) = CASE WHEN @tDecObj        IS NOT NULL THEN QUOTENAME(OBJECT_SCHEMA_NAME(@tDecObj))        + N'.' + QUOTENAME(OBJECT_NAME(@tDecObj))        END;
    DECLARE @tConfirm    nvarchar(300) = CASE WHEN @tConfirmObj    IS NOT NULL THEN QUOTENAME(OBJECT_SCHEMA_NAME(@tConfirmObj))    + N'.' + QUOTENAME(OBJECT_NAME(@tConfirmObj))    END;
    DECLARE @tCorr       nvarchar(300) = CASE WHEN @tCorrObj       IS NOT NULL THEN QUOTENAME(OBJECT_SCHEMA_NAME(@tCorrObj))       + N'.' + QUOTENAME(OBJECT_NAME(@tCorrObj))       END;
    DECLARE @tWorker     nvarchar(300) = CASE WHEN @tWorkerObj     IS NOT NULL THEN QUOTENAME(OBJECT_SCHEMA_NAME(@tWorkerObj))     + N'.' + QUOTENAME(OBJECT_NAME(@tWorkerObj))     END;
    DECLARE @tFields     nvarchar(300) = CASE WHEN @tFieldsObj     IS NOT NULL THEN QUOTENAME(OBJECT_SCHEMA_NAME(@tFieldsObj))     + N'.' + QUOTENAME(OBJECT_NAME(@tFieldsObj))     END;
    DECLARE @tSnap       nvarchar(300) = CASE WHEN @tSnapObj       IS NOT NULL THEN QUOTENAME(OBJECT_SCHEMA_NAME(@tSnapObj))       + N'.' + QUOTENAME(OBJECT_NAME(@tSnapObj))       END;
    DECLARE @tExcReq     nvarchar(300) = CASE WHEN @tExcReqObj     IS NOT NULL THEN QUOTENAME(OBJECT_SCHEMA_NAME(@tExcReqObj))     + N'.' + QUOTENAME(OBJECT_NAME(@tExcReqObj))     END;
    DECLARE @tDossierExc nvarchar(300) = CASE WHEN @tDossierExcObj IS NOT NULL THEN QUOTENAME(OBJECT_SCHEMA_NAME(@tDossierExcObj)) + N'.' + QUOTENAME(OBJECT_NAME(@tDossierExcObj)) END;
    DECLARE @tDossierDec nvarchar(300) = CASE WHEN @tDossierDecObj IS NOT NULL THEN QUOTENAME(OBJECT_SCHEMA_NAME(@tDossierDecObj)) + N'.' + QUOTENAME(OBJECT_NAME(@tDossierDecObj)) END;

    DECLARE @sql nvarchar(max);

    -- 2. Thu thập các hồ sơ DEMO-% đang bị Legal Hold (deletion_or_hold_state = 'HOLD')
    IF OBJECT_ID(N'tempdb..#HeldApps') IS NOT NULL DROP TABLE #HeldApps;
    CREATE TABLE #HeldApps (
        application_id nvarchar(50) COLLATE DATABASE_DEFAULT NOT NULL PRIMARY KEY
    );

    IF @tVersions IS NOT NULL AND COL_LENGTH(@tVersions, N'deletion_or_hold_state') IS NOT NULL
    BEGIN
        SET @sql = N'
            INSERT INTO #HeldApps (application_id)
            SELECT DISTINCT dv.application_id
            FROM ' + @tVersions + N' dv
            WHERE dv.application_id LIKE N''DEMO-%''
              AND dv.deletion_or_hold_state = ''HOLD''
              AND NOT EXISTS (
                  SELECT 1 FROM #HeldApps h WHERE h.application_id = dv.application_id COLLATE DATABASE_DEFAULT
              );';
        EXEC sys.sp_executesql @sql;
    END;

    IF @tAudit IS NOT NULL AND COL_LENGTH(@tAudit, N'deletion_or_hold_state') IS NOT NULL
    BEGIN
        SET @sql = N'
            INSERT INTO #HeldApps (application_id)
            SELECT DISTINCT a.application_id
            FROM ' + @tAudit + N' a
            WHERE a.application_id LIKE N''DEMO-%''
              AND a.deletion_or_hold_state = ''HOLD''
              AND NOT EXISTS (
                  SELECT 1 FROM #HeldApps h WHERE h.application_id = a.application_id COLLATE DATABASE_DEFAULT
              );';
        EXEC sys.sp_executesql @sql;
    END;

    -- 3. Xóa dữ liệu con/cháu theo thứ tự FK (chỉ DEMO-% và không nằm trong #HeldApps)
    IF @tResults IS NOT NULL AND @tDocs IS NOT NULL AND @tVersions IS NOT NULL
    BEGIN
        SET @sql = N'
            DELETE cr
            FROM ' + @tResults + N' cr
            INNER JOIN ' + @tDocs + N' df ON df.file_id = cr.file_id
            INNER JOIN ' + @tVersions + N' dv ON dv.dossier_version_id = df.dossier_version_id
            WHERE dv.application_id LIKE N''DEMO-%''
              AND NOT EXISTS (
                  SELECT 1 FROM #HeldApps h WHERE h.application_id = dv.application_id COLLATE DATABASE_DEFAULT
              );';
        EXEC sys.sp_executesql @sql;
    END;

    IF @tDocs IS NOT NULL AND @tVersions IS NOT NULL
    BEGIN
        SET @sql = N'
            DELETE df
            FROM ' + @tDocs + N' df
            INNER JOIN ' + @tVersions + N' dv ON dv.dossier_version_id = df.dossier_version_id
            WHERE dv.application_id LIKE N''DEMO-%''
              AND NOT EXISTS (
                  SELECT 1 FROM #HeldApps h WHERE h.application_id = dv.application_id COLLATE DATABASE_DEFAULT
              );';
        EXEC sys.sp_executesql @sql;
    END;

    DECLARE @childTables TABLE (ord int NOT NULL PRIMARY KEY, tbl nvarchar(300) NOT NULL);
    INSERT INTO @childTables (ord, tbl)
    SELECT ord, tbl
    FROM (VALUES
        (1,  @tWorker),
        (2,  @tFields),
        (3,  @tSnap),
        (4,  @tExcReq),
        (5,  @tDossierExc),
        (6,  @tDossierDec),
        (7,  @tConfirm),
        (8,  @tCorr),
        (9,  @tDec),
        (10, @tAudit),
        (11, @tVersions)
    ) v(ord, tbl)
    WHERE tbl IS NOT NULL;

    DECLARE @ord int = 1, @maxOrd int = 11, @tbl nvarchar(300);
    WHILE @ord <= @maxOrd
    BEGIN
        SELECT @tbl = tbl FROM @childTables WHERE ord = @ord;
        IF @tbl IS NOT NULL
        BEGIN
            SET @sql = N'
                DELETE t
                FROM ' + @tbl + N' t
                WHERE t.application_id LIKE N''DEMO-%''
                  AND NOT EXISTS (
                      SELECT 1 FROM #HeldApps h WHERE h.application_id = t.application_id COLLATE DATABASE_DEFAULT
                  );';
            EXEC sys.sp_executesql @sql;
        END;
        SET @tbl = NULL;
        SET @ord += 1;
    END;

    -- 4. Xóa bảng cha Applications (bỏ qua hồ sơ đang bị HOLD)
    SET @sql = N'
        DELETE a
        FROM ' + @tApps + N' a
        WHERE a.application_id LIKE N''DEMO-%''
          AND NOT EXISTS (
              SELECT 1 FROM #HeldApps h WHERE h.application_id = a.application_id COLLATE DATABASE_DEFAULT
          );';
    EXEC sys.sp_executesql @sql;

    -- 5. Seed 11 bản ghi khung DEMO-01 .. DEMO-11 (ép nvarchar(max) để tránh cắt chuỗi 4000 ký tự)
    SET @sql = CAST(N'' AS nvarchar(max)) + N'
        ;WITH DemoSeeds AS (
            SELECT * FROM (VALUES
                (N''DEMO-01'', N''LENDER_DEFAULT'', N''UNSECURED_SALARIED_LOAN'', N''Nguyễn Văn A (DEMO-01 Chuẩn)'',               N''READY_FOR_CREDIT_REVIEW'', CAST(NULL AS varchar(50)), CAST(NULL AS nvarchar(500)),                                  CAST(NULL AS varchar(300)), CAST(0 AS bit)),
                (N''DEMO-02'', N''LENDER_DEFAULT'', N''UNSECURED_SALARIED_LOAN'', N''Trần Thị B (DEMO-02 Thiếu CCCD mặt sau)'',   N''INCOMPLETE'',              CAST(NULL AS varchar(50)), CAST(NULL AS nvarchar(500)),                                  CAST(NULL AS varchar(300)), CAST(0 AS bit)),
                (N''DEMO-03'', N''LENDER_DEFAULT'', N''UNSECURED_SALARIED_LOAN'', N''Lê Văn C (DEMO-03 Thiếu sao kê lương)'',     N''INCOMPLETE'',              CAST(NULL AS varchar(50)), CAST(NULL AS nvarchar(500)),                                  CAST(NULL AS varchar(300)), CAST(0 AS bit)),
                (N''DEMO-04'', N''LENDER_DEFAULT'', N''UNSECURED_SALARIED_LOAN'', N''Phạm Thị D (DEMO-04 Hồ sơ mờ)'',             N''REVIEW_NEEDED'',           CAST(NULL AS varchar(50)), CAST(NULL AS nvarchar(500)),                                  CAST(NULL AS varchar(300)), CAST(0 AS bit)),
                (N''DEMO-05'', N''LENDER_DEFAULT'', N''UNSECURED_SALARIED_LOAN'', N''Hoàng Văn E (DEMO-05 Trang lạ / PDF gộp)'',  N''REVIEW_NEEDED'',           CAST(NULL AS varchar(50)), CAST(NULL AS nvarchar(500)),                                  CAST(NULL AS varchar(300)), CAST(0 AS bit)),
                (N''DEMO-06'', N''LENDER_DEFAULT'', N''UNSECURED_SALARIED_LOAN'', N''Vũ Thị F (DEMO-06 Tệp nghi ngờ / cách ly)'', N''REVIEW_NEEDED'',           CAST(NULL AS varchar(50)), CAST(NULL AS nvarchar(500)),                                  CAST(NULL AS varchar(300)), CAST(0 AS bit)),
                (N''DEMO-07'', N''LENDER_DEFAULT'', N''UNSECURED_SALARIED_LOAN'', N''Đặng Văn G (DEMO-07 Xung đột 409)'',         N''REVIEW_NEEDED'',           CAST(NULL AS varchar(50)), CAST(NULL AS nvarchar(500)),                                  CAST(NULL AS varchar(300)), CAST(0 AS bit)),
                (N''DEMO-08'', N''LENDER_DEFAULT'', N''UNSECURED_SALARIED_LOAN'', N''Bùi Thị H (DEMO-08 Maker-Checker 403)'',     N''REVIEW_NEEDED'',           CAST(NULL AS varchar(50)), CAST(NULL AS nvarchar(500)),                                  CAST(NULL AS varchar(300)), CAST(0 AS bit)),
                (N''DEMO-09'', N''LENDER_DEFAULT'', N''UNSECURED_SALARIED_LOAN'', N''Đỗ Văn I (DEMO-09 Đổi chính sách STALE)'',   N''STALE'',                   ''POLICY_VERSION_CHANGED'', N''Chính sách đổi từ POLICY-v1.0 lên POLICY-v2.0'',             ''BANK_STATEMENT'',         CAST(1 AS bit)),
                (N''DEMO-10'', N''LENDER_DEFAULT'', N''UNSECURED_SALARIED_LOAN'', N''Ngô Thị K (DEMO-10 AI Degraded Mode)'',     N''REVIEW_NEEDED'',           CAST(NULL AS varchar(50)), CAST(NULL AS nvarchar(500)),                                  CAST(NULL AS varchar(300)), CAST(0 AS bit)),
                (N''DEMO-11'', N''LENDER_DEFAULT'', N''UNSECURED_SALARIED_LOAN'', N''Dương Văn L (DEMO-11 Export ZIP offline)'',  N''READY_FOR_CREDIT_REVIEW'', CAST(NULL AS varchar(50)), CAST(NULL AS nvarchar(500)),                                  CAST(NULL AS varchar(300)), CAST(0 AS bit))
            ) AS v(application_id, lender_id, product_type, applicant_name, completeness_status, stale_reason_code, stale_reason_detail, affected_document_types, reopen_required_confirmation)
        )
        INSERT INTO ' + @tApps + N' (
            application_id, lender_id, product_type, applicant_name, submission_date,
            completeness_status, ai_auto_approve_blocked,
            stale_reason_code, stale_reason_detail, stale_at,
            affected_document_types, reopen_required_confirmation
        )
        SELECT
            s.application_id,
            s.lender_id,
            s.product_type,
            s.applicant_name,
            CAST(SYSUTCDATETIME() AS date),
            s.completeness_status,
            CAST(1 AS bit),
            s.stale_reason_code,
            s.stale_reason_detail,
            CASE WHEN s.stale_reason_code IS NOT NULL THEN SYSUTCDATETIME() ELSE NULL END,
            s.affected_document_types,
            s.reopen_required_confirmation
        FROM DemoSeeds s
        WHERE NOT EXISTS (
            SELECT 1 FROM ' + @tApps + N' a WHERE a.application_id = s.application_id COLLATE DATABASE_DEFAULT
        );';
    EXEC sys.sp_executesql @sql;

    DECLARE @heldCount int = (SELECT COUNT(*) FROM #HeldApps);
    DROP TABLE #HeldApps;

    COMMIT TRANSACTION;
    PRINT N'reset_demo_data.sql completed (DEMO-01 .. DEMO-11). LegalHold skipped: ' + CAST(@heldCount AS nvarchar(20));
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    IF OBJECT_ID(N'tempdb..#HeldApps') IS NOT NULL DROP TABLE #HeldApps;
    THROW;
END CATCH;
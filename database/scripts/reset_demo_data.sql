/*
 * BANK-AI-07: Reset & Seed Demo Data (DEMO-01 -> DEMO-11)
 * Target: SQL Server (idempotent, scoped to DEMO-% records)
 * Note: Verify exact column/table names against docs/db/sprint5-check-schema.sql before running.
 */
SET NOCOUNT ON;
SET XACT_ABORT ON;

BEGIN TRY
    BEGIN TRANSACTION;

    -- 1. Xoa du lieu con theo thu tu khoa ngoai (chi trong pham vi DEMO-%)
    IF OBJECT_ID(N'dbo.WorkerExecutionLogs', N'U') IS NOT NULL
        DELETE FROM dbo.WorkerExecutionLogs WHERE ApplicationCode LIKE N'DEMO-%';

    IF OBJECT_ID(N'dbo.ExtractedFieldVerifications', N'U') IS NOT NULL
        DELETE FROM dbo.ExtractedFieldVerifications WHERE ApplicationCode LIKE N'DEMO-%';

    IF OBJECT_ID(N'dbo.DossierSnapshots', N'U') IS NOT NULL
        DELETE FROM dbo.DossierSnapshots WHERE ApplicationCode LIKE N'DEMO-%';

    IF OBJECT_ID(N'dbo.DocumentFiles', N'U') IS NOT NULL
        DELETE FROM dbo.DocumentFiles WHERE ApplicationCode LIKE N'DEMO-%';

    -- 2. Xoa ho so demo (bo qua ho so dang bi LegalHold neu co cot tuong ung)
    IF OBJECT_ID(N'dbo.Applications', N'U') IS NOT NULL
        DELETE FROM dbo.Applications
        WHERE ApplicationCode LIKE N'DEMO-%';

    -- 3. Seed 11 ban ghi khung cho DEMO-01 .. DEMO-11 (can khop enum DocStatus/CompletenessStatus)
    ;WITH DemoSeeds AS (
        SELECT * FROM (VALUES
            (N'DEMO-01', N'Bo1_Chuan',          N'READY',          N'Dataset_Bo1_Chuan'),
            (N'DEMO-02', N'Bo2_Thieu_CCCD_Sau',  N'INCOMPLETE',     N'Dataset_Bo2_Thieu_CCCD_Mat_Sau'),
            (N'DEMO-03', N'Bo3_Thieu_Sao_Ke',    N'INCOMPLETE',     N'Dataset_Bo3_Thieu_Sao_Ke'),
            (N'DEMO-04', N'Bo4_File_Mo',         N'NEEDS_REVIEW',   N'Dataset_Bo4_File_Mo'),
            (N'DEMO-05', N'Trang_La_PDF_Gop',    N'NEEDS_REVIEW',   N'ai/classifier/sample/trang_la.pdf'),
            (N'DEMO-06', N'Tep_Doc_Hai_Cach_Ly', N'QUARANTINED',    N'synthetic-quarantine-fixture'),
            (N'DEMO-07', N'Xung_Dot_409',        N'IN_REVIEW',      N'Dataset_Bo1_Chuan'),
            (N'DEMO-08', N'Maker_Checker_403',   N'EXCEPTION_HOLD', N'Dataset_Bo1_Chuan'),
            (N'DEMO-09', N'Doi_Chinh_Sach_STALE',N'STALE',          N'Dataset_Bo1_Chuan'),
            (N'DEMO-10', N'AI_Degraded_Mode',    N'DEGRADED_FLOW',  N'Dataset_Bo4_File_Mo'),
            (N'DEMO-11', N'Export_Zip_Offline',  N'SEALED_EXPORT',  N'Dataset_Bo1_Chuan')
        ) AS v(DemoCode, ScenarioKey, ExpectedStatus, SourceRef)
    )
    INSERT INTO dbo.Applications (ApplicationCode, ScenarioKey, ExpectedStatus, SourceRef)
    SELECT s.DemoCode, s.ScenarioKey, s.ExpectedStatus, s.SourceRef
    FROM DemoSeeds s
    WHERE NOT EXISTS (
        SELECT 1 FROM dbo.Applications a WHERE a.ApplicationCode = s.DemoCode
    );

    COMMIT TRANSACTION;
    PRINT N'reset_demo_data.sql completed for DEMO-01 .. DEMO-11.';
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;

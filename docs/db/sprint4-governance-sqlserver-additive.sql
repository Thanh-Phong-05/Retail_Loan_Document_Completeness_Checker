-- Additive SQL Server migration for Sprint 4 governance & 3-layer verification tables
IF OBJECT_ID('dbo.Applications', 'U') IS NULL
BEGIN
    PRINT 'SKIPPED: Table dbo.Applications does not exist. Run base schema first.';
END
ELSE
BEGIN
    IF COL_LENGTH('dbo.Applications', 'lender_id') IS NULL
        ALTER TABLE dbo.Applications
            ADD lender_id VARCHAR(50) NULL
                CONSTRAINT DF_Applications_lender_id DEFAULT 'LENDER_DEFAULT' WITH VALUES;

    IF COL_LENGTH('dbo.Applications', 'ai_auto_approve_blocked') IS NULL
        ALTER TABLE dbo.Applications
            ADD ai_auto_approve_blocked BIT NULL
                CONSTRAINT DF_Applications_ai_auto_approve_blocked DEFAULT 1 WITH VALUES;

    -- Keep NULL for legacy/unassigned dossiers so customers cannot claim by applicant_name.
    IF COL_LENGTH('dbo.Applications', 'owner_subject') IS NULL
        ALTER TABLE dbo.Applications ADD owner_subject NVARCHAR(200) NULL;
END;

IF OBJECT_ID('dbo.ExtractedFieldVerifications', 'U') IS NULL
BEGIN
    CREATE TABLE dbo.ExtractedFieldVerifications (
        field_verification_id VARCHAR(50) NOT NULL PRIMARY KEY,
        application_id VARCHAR(50) NOT NULL,
        dossier_version INT NOT NULL,
        lender_id VARCHAR(50) NOT NULL
            CONSTRAINT DF_ExtractedFields_lender_id DEFAULT 'LENDER_DEFAULT',
        file_id VARCHAR(50) NULL,
        doc_type VARCHAR(50) NULL,
        field_key VARCHAR(100) NOT NULL,
        field_label NVARCHAR(200) NULL,
        raw_value NVARCHAR(1000) NULL,
        normalized_value NVARCHAR(1000) NULL,
        verified_value NVARCHAR(1000) NULL,
        verification_status VARCHAR(30) NOT NULL
            CONSTRAINT DF_ExtractedFields_status DEFAULT 'UNVERIFIED',
        page_number INT NULL,
        confidence FLOAT NULL,
        verified_by NVARCHAR(200) NULL,
        verified_at DATETIME2(6) NULL,
        updated_at DATETIME2(6) NOT NULL,
        CONSTRAINT UQ_ExtractedFields_AppVersionKey UNIQUE (application_id, dossier_version, field_key)
    );
END;

IF NOT EXISTS (
    SELECT 1 FROM sys.indexes
    WHERE name = 'IX_ExtractedFields_AppVersionOrder'
      AND object_id = OBJECT_ID('dbo.ExtractedFieldVerifications')
)
    CREATE INDEX IX_ExtractedFields_AppVersionOrder
        ON dbo.ExtractedFieldVerifications(application_id, dossier_version, page_number, field_key);

IF OBJECT_ID('dbo.DossierSnapshots', 'U') IS NULL
BEGIN
    CREATE TABLE dbo.DossierSnapshots (
        snapshot_id VARCHAR(50) NOT NULL PRIMARY KEY,
        application_id VARCHAR(50) NOT NULL,
        dossier_version INT NOT NULL,
        lender_id VARCHAR(50) NOT NULL
            CONSTRAINT DF_DossierSnapshots_lender_id DEFAULT 'LENDER_DEFAULT',
        snapshot_sha256 VARCHAR(64) NOT NULL,
        files_manifest_sha256 VARCHAR(64) NOT NULL,
        fields_manifest_sha256 VARCHAR(64) NOT NULL,
        canonical_payload NVARCHAR(4000) NULL,
        sealed_by NVARCHAR(200) NOT NULL,
        sealed_at DATETIME2(6) NOT NULL,
        status VARCHAR(30) NOT NULL
            CONSTRAINT DF_DossierSnapshots_status DEFAULT 'SEALED',
        CONSTRAINT UQ_DossierSnapshots_AppVersion UNIQUE (application_id, dossier_version)
    );
END;

IF OBJECT_ID('dbo.ExceptionRequests', 'U') IS NULL
BEGIN
    CREATE TABLE dbo.ExceptionRequests (
        exception_id VARCHAR(50) NOT NULL PRIMARY KEY,
        application_id VARCHAR(50) NOT NULL,
        dossier_version INT NOT NULL,
        lender_id VARCHAR(50) NOT NULL
            CONSTRAINT DF_ExceptionRequests_lender_id DEFAULT 'LENDER_DEFAULT',
        exception_type VARCHAR(60) NOT NULL,
        justification NVARCHAR(1000) NOT NULL,
        status VARCHAR(30) NOT NULL
            CONSTRAINT DF_ExceptionRequests_status DEFAULT 'PENDING_APPROVAL',
        maker_user_id NVARCHAR(200) NOT NULL,
        maker_role VARCHAR(50) NOT NULL,
        maker_submitted_at DATETIME2(6) NOT NULL,
        checker_user_id NVARCHAR(200) NULL,
        checker_role VARCHAR(50) NULL,
        checker_comment NVARCHAR(1000) NULL,
        checker_decided_at DATETIME2(6) NULL,
        expires_at DATETIME2(6) NULL,
        snapshot_sha256 VARCHAR(64) NULL
    );
END
ELSE
BEGIN
    IF COL_LENGTH('dbo.ExceptionRequests', 'expires_at') IS NULL
        ALTER TABLE dbo.ExceptionRequests
            ADD expires_at DATETIME2(6) NULL;
END;

IF NOT EXISTS (
    SELECT 1 FROM sys.indexes
    WHERE name = 'IX_ExceptionRequests_AppSubmitted'
      AND object_id = OBJECT_ID('dbo.ExceptionRequests')
)
    CREATE INDEX IX_ExceptionRequests_AppSubmitted
        ON dbo.ExceptionRequests(application_id, maker_submitted_at DESC);

IF NOT EXISTS (
    SELECT 1 FROM sys.indexes
    WHERE name = 'IX_ExceptionRequests_AppVersionStatus'
      AND object_id = OBJECT_ID('dbo.ExceptionRequests')
)
    CREATE INDEX IX_ExceptionRequests_AppVersionStatus
        ON dbo.ExceptionRequests(application_id, dossier_version, status);

IF OBJECT_ID('dbo.DossierDecisionHistory', 'U') IS NULL
BEGIN
    CREATE TABLE dbo.DossierDecisionHistory (
        decision_id VARCHAR(50) NOT NULL PRIMARY KEY,
        application_id VARCHAR(50) NOT NULL,
        dossier_version INT NOT NULL,
        lender_id VARCHAR(50) NOT NULL
            CONSTRAINT DF_DossierDecisionHistory_lender_id DEFAULT 'LENDER_DEFAULT',
        decision_type VARCHAR(40) NOT NULL,
        actor_id NVARCHAR(200) NOT NULL,
        actor_role VARCHAR(50) NOT NULL,
        reason_code VARCHAR(100) NULL,
        comment NVARCHAR(1000) NULL,
        snapshot_sha256 VARCHAR(64) NULL,
        camunda_variable_sent VARCHAR(200) NULL,
        created_at DATETIME2(6) NOT NULL
    );
END;

IF NOT EXISTS (
    SELECT 1 FROM sys.indexes
    WHERE name = 'IX_DossierDecisionHistory_AppCreated'
      AND object_id = OBJECT_ID('dbo.DossierDecisionHistory')
)
    CREATE INDEX IX_DossierDecisionHistory_AppCreated
        ON dbo.DossierDecisionHistory(application_id, created_at DESC);

-- Tùy chọn: Chỉ bỏ comment và chạy tay trên SQL Server nếu database cũ còn bản ghi mang mã 'DEFAULT_LENDER' hoặc 'UNIT-BANK-VN'
/*
IF OBJECT_ID('dbo.Applications', 'U') IS NOT NULL
    UPDATE dbo.Applications
    SET lender_id = 'LENDER_DEFAULT'
    WHERE lender_id IN ('DEFAULT_LENDER', 'UNIT-BANK-VN') OR lender_id IS NULL;

IF OBJECT_ID('dbo.ExtractedFieldVerifications', 'U') IS NOT NULL
    UPDATE dbo.ExtractedFieldVerifications
    SET lender_id = 'LENDER_DEFAULT'
    WHERE lender_id IN ('DEFAULT_LENDER', 'UNIT-BANK-VN') OR lender_id IS NULL;

IF OBJECT_ID('dbo.DossierSnapshots', 'U') IS NOT NULL
    UPDATE dbo.DossierSnapshots
    SET lender_id = 'LENDER_DEFAULT'
    WHERE lender_id IN ('DEFAULT_LENDER', 'UNIT-BANK-VN') OR lender_id IS NULL;

IF OBJECT_ID('dbo.ExceptionRequests', 'U') IS NOT NULL
    UPDATE dbo.ExceptionRequests
    SET lender_id = 'LENDER_DEFAULT'
    WHERE lender_id IN ('DEFAULT_LENDER', 'UNIT-BANK-VN') OR lender_id IS NULL;

IF OBJECT_ID('dbo.DossierDecisionHistory', 'U') IS NOT NULL
    UPDATE dbo.DossierDecisionHistory
    SET lender_id = 'LENDER_DEFAULT'
    WHERE lender_id IN ('DEFAULT_LENDER', 'UNIT-BANK-VN') OR lender_id IS NULL;

IF OBJECT_ID('dbo.DecisionHistory', 'U') IS NOT NULL
    UPDATE dbo.DecisionHistory
    SET lender_id = 'LENDER_DEFAULT'
    WHERE lender_id IN ('DEFAULT_LENDER', 'UNIT-BANK-VN') OR lender_id IS NULL;

IF OBJECT_ID('dbo.app_users', 'U') IS NOT NULL
    UPDATE dbo.app_users
    SET lender_id = 'LENDER_DEFAULT'
    WHERE lender_id IN ('DEFAULT_LENDER', 'UNIT-BANK-VN');
*/
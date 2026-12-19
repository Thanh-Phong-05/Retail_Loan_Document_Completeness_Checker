-- Additive migration for P2: Maker-Checker Exceptions & Persistent DB Users (RFP REV 02, REV 05, SEC 01)
IF OBJECT_ID('dbo.dossier_exceptions', 'U') IS NULL
BEGIN
    CREATE TABLE dbo.dossier_exceptions (
        exception_id VARCHAR(50) NOT NULL PRIMARY KEY,
        application_id VARCHAR(50) NOT NULL,
        dossier_version INT NOT NULL,
        doc_type VARCHAR(50) NOT NULL,
        basis NVARCHAR(500) NOT NULL,
        scope NVARCHAR(300) NOT NULL,
        requested_by NVARCHAR(200) NOT NULL,
        approved_by NVARCHAR(200) NULL,
        decision_note NVARCHAR(500) NULL,
        status VARCHAR(30) NOT NULL,
        expires_at DATETIME2(6) NOT NULL,
        created_at DATETIME2(6) NOT NULL,
        decided_at DATETIME2(6) NULL
    );
END
ELSE
BEGIN
    -- Widen VARCHAR -> NVARCHAR to preserve Vietnamese usernames/display names.
    IF EXISTS (
        SELECT 1 FROM sys.columns c
        INNER JOIN sys.types t ON c.user_type_id = t.user_type_id
        WHERE c.object_id = OBJECT_ID('dbo.dossier_exceptions')
          AND c.name = 'requested_by' AND t.name = 'varchar'
    )
        ALTER TABLE dbo.dossier_exceptions ALTER COLUMN requested_by NVARCHAR(200) NOT NULL;

    IF EXISTS (
        SELECT 1 FROM sys.columns c
        INNER JOIN sys.types t ON c.user_type_id = t.user_type_id
        WHERE c.object_id = OBJECT_ID('dbo.dossier_exceptions')
          AND c.name = 'approved_by' AND t.name = 'varchar'
    )
        ALTER TABLE dbo.dossier_exceptions ALTER COLUMN approved_by NVARCHAR(200) NULL;
END;

IF NOT EXISTS (
    SELECT 1 FROM sys.indexes
    WHERE name = 'IX_dossier_exceptions_app'
      AND object_id = OBJECT_ID('dbo.dossier_exceptions')
)
    CREATE INDEX IX_dossier_exceptions_app
        ON dbo.dossier_exceptions(application_id, created_at DESC);

IF NOT EXISTS (
    SELECT 1 FROM sys.indexes
    WHERE name = 'IX_dossier_exceptions_app_ver_status'
      AND object_id = OBJECT_ID('dbo.dossier_exceptions')
)
    CREATE INDEX IX_dossier_exceptions_app_ver_status
        ON dbo.dossier_exceptions(application_id, dossier_version, status);

IF OBJECT_ID('dbo.app_users', 'U') IS NULL
BEGIN
    CREATE TABLE dbo.app_users (
        username VARCHAR(100) NOT NULL PRIMARY KEY,
        password_hash VARCHAR(255) NOT NULL,
        full_name NVARCHAR(200) NOT NULL,
        phone VARCHAR(30) NULL,
        role VARCHAR(30) NOT NULL,
        lender_id VARCHAR(50) NOT NULL,
        created_at DATETIME2(6) NOT NULL
    );
END;

IF NOT EXISTS (
    SELECT 1 FROM sys.indexes
    WHERE name = 'IX_app_users_lender_role'
      AND object_id = OBJECT_ID('dbo.app_users')
)
    CREATE INDEX IX_app_users_lender_role
        ON dbo.app_users(lender_id, role);
-- Additive migration for P1.2 Human-in-the-loop document review (RFP REV 01, REV 03, DAT 03)
IF OBJECT_ID('dbo.document_files', 'U') IS NULL
BEGIN
    PRINT 'SKIPPED: Table dbo.document_files does not exist. Verify @Table(name=...) in DocumentFile.java or run base schema first.';
END
ELSE
BEGIN
    IF COL_LENGTH('dbo.document_files', 'reviewer_decision') IS NULL
        ALTER TABLE dbo.document_files ADD reviewer_decision VARCHAR(30) NULL;
    IF COL_LENGTH('dbo.document_files', 'reviewer_override_doc_type') IS NULL
        ALTER TABLE dbo.document_files ADD reviewer_override_doc_type VARCHAR(50) NULL;
    IF COL_LENGTH('dbo.document_files', 'reviewer_note') IS NULL
        ALTER TABLE dbo.document_files ADD reviewer_note NVARCHAR(500) NULL;
    IF COL_LENGTH('dbo.document_files', 'reviewed_by') IS NULL
        ALTER TABLE dbo.document_files ADD reviewed_by NVARCHAR(200) NULL;
    IF COL_LENGTH('dbo.document_files', 'reviewed_at') IS NULL
        ALTER TABLE dbo.document_files ADD reviewed_at DATETIME2(6) NULL;
END;
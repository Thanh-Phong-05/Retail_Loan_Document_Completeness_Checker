IF OBJECT_ID(N'dbo.WorkerExecutionLogs', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.WorkerExecutionLogs
    (
        execution_id VARCHAR(36) NOT NULL,
        idempotency_key VARCHAR(255) NOT NULL,
        tenant_id VARCHAR(100) NOT NULL,
        application_id VARCHAR(50) NOT NULL,
        dossier_version BIGINT NOT NULL,
        worker_type VARCHAR(100) NOT NULL,

        status VARCHAR(30) NOT NULL,

        result_payload NVARCHAR(MAX) NULL,

        attempt_count INT NOT NULL
            CONSTRAINT DF_WorkerExecutionLogs_AttemptCount DEFAULT 0,

        lease_token VARCHAR(36) NULL,
        lease_until DATETIMEOFFSET(7) NULL,
        next_retry_at DATETIMEOFFSET(7) NULL,

        last_error NVARCHAR(2000) NULL,

        created_at DATETIMEOFFSET(7) NOT NULL,
        updated_at DATETIMEOFFSET(7) NOT NULL,
        completed_at DATETIMEOFFSET(7) NULL,

        CONSTRAINT PK_WorkerExecutionLogs
            PRIMARY KEY (execution_id),

        CONSTRAINT UQ_WorkerExecutionLogs_IdempotencyKey
            UNIQUE (idempotency_key),

        CONSTRAINT CK_WorkerExecutionLogs_Status
            CHECK (status IN (
                'PROCESSING',
                'COMPLETED',
                'FAILED',
                'REQUIRES_INTERVENTION'
            )),

        CONSTRAINT CK_WorkerExecutionLogs_AttemptCount
            CHECK (attempt_count >= 0),

        CONSTRAINT CK_WorkerExecutionLogs_CompletedPayload
            CHECK (
                status <> 'COMPLETED'
                OR result_payload IS NOT NULL
            )
    );

    CREATE INDEX IX_WorkerExecutionLogs_Status_LeaseUntil
        ON dbo.WorkerExecutionLogs(status, lease_until);

    CREATE INDEX IX_WorkerExecutionLogs_NextRetryAt
        ON dbo.WorkerExecutionLogs(status, next_retry_at);
END;
GO

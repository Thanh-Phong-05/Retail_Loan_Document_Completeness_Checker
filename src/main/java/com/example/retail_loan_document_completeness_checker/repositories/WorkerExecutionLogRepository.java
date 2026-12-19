package com.example.retail_loan_document_completeness_checker.repositories;

import com.example.retail_loan_document_completeness_checker.models.WorkerExecutionLog;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.time.Instant;

public interface WorkerExecutionLogRepository
        extends JpaRepository<WorkerExecutionLog, String> {

    Optional<WorkerExecutionLog> findByIdempotencyKey(String idempotencyKey);

    boolean existsByIdempotencyKeyAndStatus(
            String idempotencyKey,
            WorkerExecutionLog.Status status
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT w
            FROM WorkerExecutionLog w
            WHERE w.idempotencyKey = :idempotencyKey
            """)
    Optional<WorkerExecutionLog> findByIdempotencyKeyForUpdate(
            @Param("idempotencyKey") String idempotencyKey
    );

    @Transactional
    @Modifying
    @Query(value = """
        IF NOT EXISTS (
            SELECT 1
            FROM WorkerExecutionLogs WITH (UPDLOCK, HOLDLOCK)
            WHERE idempotency_key = :idempotencyKey
        )
        BEGIN
            INSERT INTO WorkerExecutionLogs (
                execution_id,
                idempotency_key,
                tenant_id,
                application_id,
                dossier_version,
                worker_type,
                status,
                attempt_count,
                created_at,
                updated_at
            )
            VALUES (
                :executionId,
                :idempotencyKey,
                :tenantId,
                :applicationId,
                :dossierVersion,
                :workerType,
                'PROCESSING',
                0,
                :createdAt,
                :updatedAt
            )
        END
        """, nativeQuery = true)
    int insertIfAbsent(
            @Param("executionId") String executionId,
            @Param("idempotencyKey") String idempotencyKey,
            @Param("tenantId") String tenantId,
            @Param("applicationId") String applicationId,
            @Param("dossierVersion") long dossierVersion,
            @Param("workerType") String workerType,
            @Param("createdAt") Instant createdAt,
            @Param("updatedAt") Instant updatedAt
    );


    @Transactional
    @Modifying
    @Query(value = """
        UPDATE WorkerExecutionLogs
        SET status = 'PROCESSING',
            lease_token = :leaseToken,
            lease_until = :leaseUntil,
            attempt_count = attempt_count + 1,
            next_retry_at = NULL,
            last_error = NULL,
            updated_at = :now
        WHERE idempotency_key = :idempotencyKey
          AND status IN ('PROCESSING', 'FAILED')
          AND (
              lease_token IS NULL
              OR lease_until IS NULL
              OR lease_until <= :now
          )
          AND (next_retry_at IS NULL OR next_retry_at <= :now)
          AND attempt_count < 3
        """, nativeQuery = true)
    int claimLease(
            @Param("idempotencyKey") String idempotencyKey,
            @Param("leaseToken") String leaseToken,
            @Param("leaseUntil") Instant leaseUntil,
            @Param("now") Instant now
    );

    @Transactional
    @Modifying
    @Query(value = """
    UPDATE WorkerExecutionLogs
    SET status = 'COMPLETED',
        result_payload = :resultPayload,
        lease_token = NULL,
        lease_until = NULL,
        next_retry_at = NULL,
        last_error = NULL,
        completed_at = :now,
        updated_at = :now
    WHERE idempotency_key = :idempotencyKey
      AND lease_token = :leaseToken
      AND status = 'PROCESSING'
      AND lease_until > :now
    """, nativeQuery = true)
    int completeLease(
            @Param("idempotencyKey") String idempotencyKey,
            @Param("leaseToken") String leaseToken,
            @Param("resultPayload") String resultPayload,
            @Param("now") Instant now
    );

    @Transactional
    @Modifying
    @Query(value = """
    UPDATE WorkerExecutionLogs
    SET status = CASE
            WHEN attempt_count >= 3 THEN 'REQUIRES_INTERVENTION'
            ELSE 'FAILED'
        END,
        next_retry_at = CASE
            WHEN attempt_count >= 3 THEN NULL
            ELSE :nextRetryAt
        END,
        lease_token = NULL,
        lease_until = NULL,
        last_error = :errorMessage,
        updated_at = :now
    WHERE idempotency_key = :idempotencyKey
      AND lease_token = :leaseToken
      AND status = 'PROCESSING'
      AND lease_until > :now
    """, nativeQuery = true)
    int failLease(
            @Param("idempotencyKey") String idempotencyKey,
            @Param("leaseToken") String leaseToken,
            @Param("nextRetryAt") Instant nextRetryAt,
            @Param("errorMessage") String errorMessage,
            @Param("now") Instant now
    );


}


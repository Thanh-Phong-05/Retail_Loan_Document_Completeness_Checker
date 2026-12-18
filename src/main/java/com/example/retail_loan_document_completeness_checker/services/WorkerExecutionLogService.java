package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.models.WorkerExecutionLog;
import com.example.retail_loan_document_completeness_checker.repositories.WorkerExecutionLogRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

@Service
public class WorkerExecutionLogService {

    private static final int MAX_ATTEMPTS = 3;
    private static final Duration LEASE_DURATION =
            Duration.ofMinutes(10);

    private final WorkerExecutionLogRepository repository;

    public WorkerExecutionLogService(
            WorkerExecutionLogRepository repository
    ) {
        this.repository = repository;
    }

    public enum ClaimStatus {
        ACQUIRED,
        ALREADY_COMPLETED,
        BUSY,
        REQUIRES_INTERVENTION
    }

    public record ClaimResult(
            ClaimStatus status,
            String idempotencyKey,
            String leaseToken,
            String resultPayload
    ) {
    }
    public record FailureResult(
            boolean updated,
            int attemptCount,
            Instant nextRetryAt,
            boolean requiresIntervention
    ) {
    }

    @Transactional
    public ClaimResult claim(
            String tenantId,
            String applicationId,
            long dossierVersion,
            String workerType
    ) {
        validateInput(
                tenantId,
                applicationId,
                dossierVersion,
                workerType
        );

        Instant now = Instant.now();

        String idempotencyKey = buildIdempotencyKey(
                tenantId,
                applicationId,
                dossierVersion,
                workerType
        );

        repository.insertIfAbsent(
                UUID.randomUUID().toString(),
                idempotencyKey,
                tenantId,
                applicationId,
                dossierVersion,
                workerType,
                now,
                now
        );

        Optional<WorkerExecutionLog> existing =
                repository.findByIdempotencyKeyForUpdate(
                        idempotencyKey
                );

        if (existing.isEmpty()) {
            throw new IllegalStateException(
                    "Worker execution log was not found."
            );
        }

        WorkerExecutionLog log = existing.get();

        if (log.getStatus() == WorkerExecutionLog.Status.COMPLETED) {
            return new ClaimResult(
                    ClaimStatus.ALREADY_COMPLETED,
                    idempotencyKey,
                    null,
                    log.getResultPayload()
            );
        }

        if (log.getStatus()
                == WorkerExecutionLog.Status.REQUIRES_INTERVENTION) {
            return new ClaimResult(
                    ClaimStatus.REQUIRES_INTERVENTION,
                    idempotencyKey,
                    null,
                    null
            );
        }

        // Không chiếm lease khi Worker khác vẫn đang xử lý.
        if (log.getLeaseToken() != null
                && log.getLeaseUntil() != null
                && log.getLeaseUntil().isAfter(now)) {
            return new ClaimResult(
                    ClaimStatus.BUSY,
                    idempotencyKey,
                    null,
                    null
            );
        }

        // Chưa đến thời điểm được phép retry.
        if (log.getNextRetryAt() != null
                && log.getNextRetryAt().isAfter(now)) {
            return new ClaimResult(
                    ClaimStatus.BUSY,
                    idempotencyKey,
                    null,
                    null
            );
        }

        // Chỉ chuyển sang can thiệp thủ công khi đã hết lượt.
        if (log.getAttemptCount() >= MAX_ATTEMPTS) {
            log.setStatus(
                    WorkerExecutionLog.Status.REQUIRES_INTERVENTION
            );
            log.setUpdatedAt(now);

            return new ClaimResult(
                    ClaimStatus.REQUIRES_INTERVENTION,
                    idempotencyKey,
                    null,
                    null
            );
        }

        String leaseToken = UUID.randomUUID().toString();

        int claimed = repository.claimLease(
                idempotencyKey,
                leaseToken,
                now.plus(LEASE_DURATION),
                now
        );

        if (claimed == 1) {
            return new ClaimResult(
                    ClaimStatus.ACQUIRED,
                    idempotencyKey,
                    leaseToken,
                    null
            );
        }

        return new ClaimResult(
                ClaimStatus.BUSY,
                idempotencyKey,
                null,
                null
        );
    }
    @Transactional
    public FailureResult recordFailure(
            String idempotencyKey,
            String leaseToken,
            String errorMessage
    ) {
        if (idempotencyKey == null || idempotencyKey.isBlank()
                || leaseToken == null || leaseToken.isBlank()) {
            throw new IllegalArgumentException(
                    "Idempotency key and lease token are required."
            );
        }

        Instant now = Instant.now();

        Optional<WorkerExecutionLog> existing =
                repository.findByIdempotencyKeyForUpdate(idempotencyKey);

        if (existing.isEmpty()) {
            return new FailureResult(false, 0, null, false);
        }

        WorkerExecutionLog log = existing.get();

        if (log.getStatus() != WorkerExecutionLog.Status.PROCESSING
                || !leaseToken.equals(log.getLeaseToken())
                || log.getLeaseUntil() == null
                || !log.getLeaseUntil().isAfter(now)) {
            return new FailureResult(
                    false,
                    log.getAttemptCount(),
                    log.getNextRetryAt(),
                    log.getStatus()
                            == WorkerExecutionLog.Status.REQUIRES_INTERVENTION
            );
        }

        int attemptCount = log.getAttemptCount();

        boolean requiresIntervention = attemptCount >= MAX_ATTEMPTS;

        Instant nextRetryAt = null;

        if (!requiresIntervention) {
            // Lần 1: 2 giây; lần 2: 4 giây.
            long delaySeconds = 1L << attemptCount;
            nextRetryAt = now.plusSeconds(delaySeconds);
        }

        String safeErrorMessage = errorMessage == null
                ? "Unknown worker error."
                : errorMessage;

        if (safeErrorMessage.length() > 2000) {
            safeErrorMessage = safeErrorMessage.substring(0, 2000);
        }

        int updated = repository.failLease(
                idempotencyKey,
                leaseToken,
                nextRetryAt,
                safeErrorMessage,
                now
        );

        return new FailureResult(
                updated == 1,
                attemptCount,
                nextRetryAt,
                requiresIntervention && updated == 1
        );
    }

    private String buildIdempotencyKey(
            String tenantId,
            String applicationId,
            long dossierVersion,
            String workerType
    ) {
        String canonical = tenantId.length() + ":" + tenantId
                + applicationId.length() + ":" + applicationId
                + dossierVersion + ":"
                + workerType.length() + ":" + workerType;

        try {
            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(
                    canonical.getBytes(StandardCharsets.UTF_8)
            );

            return HexFormat.of().formatHex(hash);

        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 algorithm is unavailable.",
                    exception
            );
        }
    }

    private void validateInput(
            String tenantId,
            String applicationId,
            long dossierVersion,
            String workerType
    ) {
        if (tenantId == null || tenantId.isBlank()
                || applicationId == null || applicationId.isBlank()
                || workerType == null || workerType.isBlank()
                || dossierVersion <= 0) {
            throw new IllegalArgumentException(
                    "Invalid worker execution identity."
            );
        }
    }
}

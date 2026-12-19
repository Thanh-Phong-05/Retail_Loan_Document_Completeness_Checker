package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.models.WorkerExecutionLog;
import com.example.retail_loan_document_completeness_checker.repositories.WorkerExecutionLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WorkerExecutionLogServiceTests {

    @Mock
    private WorkerExecutionLogRepository repository;

    @InjectMocks
    private WorkerExecutionLogService service;

    private static final String TENANT = "<default>";
    private static final String APPLICATION = "APP-TEST-001";
    private static final long VERSION = 1L;
    private static final String WORKER = "ocr-check";
    private static final String LEASE_TOKEN = "lease-token-test";

    private WorkerExecutionLog createLog(
            WorkerExecutionLog.Status status,
            int attemptCount
    ) {
        WorkerExecutionLog log = new WorkerExecutionLog();

        log.setExecutionId("execution-test");
        log.setIdempotencyKey("key-test");
        log.setTenantId(TENANT);
        log.setApplicationId(APPLICATION);
        log.setDossierVersion(VERSION);
        log.setWorkerType(WORKER);
        log.setStatus(status);
        log.setAttemptCount(attemptCount);
        log.setCreatedAt(Instant.now());
        log.setUpdatedAt(Instant.now());

        return log;
    }

    @BeforeEach
    void setUp() {
        lenient().when(repository.insertIfAbsent(
                anyString(),
                anyString(),
                anyString(),
                anyString(),
                anyLong(),
                anyString(),
                any(Instant.class),
                any(Instant.class)
        )).thenReturn(1);
    }

    // 1. Claim mới thành công

    @Test
    void shouldAcquireNewWorkerExecution() {
        WorkerExecutionLog log = createLog(
                WorkerExecutionLog.Status.PROCESSING, 0
        );

        when(repository.findByIdempotencyKeyForUpdate(anyString()))
                .thenReturn(Optional.of(log));

        when(repository.claimLease(
                anyString(),
                anyString(),
                any(Instant.class),
                any(Instant.class)
        )).thenReturn(1);

        var result = service.claim(
                TENANT, APPLICATION, VERSION, WORKER
        );

        assertThat(result.status())
                .isEqualTo(WorkerExecutionLogService.ClaimStatus.ACQUIRED);

        assertThat(result.idempotencyKey()).hasSize(64);
        assertThat(result.leaseToken()).isNotBlank();
        assertThat(result.resultPayload()).isNull();

        verify(repository).claimLease(
                eq(result.idempotencyKey()),
                eq(result.leaseToken()),
                any(Instant.class),
                any(Instant.class)
        );
    }

    // 2. Job đã hoàn thành

    @Test
    void shouldReturnSavedResultWhenAlreadyCompleted() {
        WorkerExecutionLog log = createLog(
                WorkerExecutionLog.Status.COMPLETED, 1
        );

        log.setResultPayload("{\"nationalIdStatus\":\"VALID\"}");

        when(repository.findByIdempotencyKeyForUpdate(anyString()))
                .thenReturn(Optional.of(log));

        var result = service.claim(
                TENANT, APPLICATION, VERSION, WORKER
        );

        assertThat(result.status())
                .isEqualTo(WorkerExecutionLogService.ClaimStatus.ALREADY_COMPLETED);

        assertThat(result.resultPayload())
                .isEqualTo("{\"nationalIdStatus\":\"VALID\"}");

        assertThat(result.leaseToken()).isNull();

        verify(repository, never()).claimLease(
                anyString(), anyString(),
                any(Instant.class), any(Instant.class)
        );
    }

    // 3. Worker khác đang giữ lease

    @Test
    void shouldReturnBusyWhenAnotherWorkerOwnsLease() {
        WorkerExecutionLog log = createLog(
                WorkerExecutionLog.Status.PROCESSING, 1
        );

        log.setLeaseToken("another-worker-token");
        log.setLeaseUntil(Instant.now().plusSeconds(300));

        when(repository.findByIdempotencyKeyForUpdate(anyString()))
                .thenReturn(Optional.of(log));

        var result = service.claim(
                TENANT, APPLICATION, VERSION, WORKER
        );

        assertThat(result.status())
                .isEqualTo(WorkerExecutionLogService.ClaimStatus.BUSY);

        verify(repository, never()).claimLease(
                anyString(), anyString(),
                any(Instant.class), any(Instant.class)
        );
    }

    // 4. Chưa đến thời điểm retry

    @Test
    void shouldReturnBusyWhenRetryTimeHasNotArrived() {
        WorkerExecutionLog log = createLog(
                WorkerExecutionLog.Status.FAILED, 1
        );

        log.setNextRetryAt(Instant.now().plusSeconds(30));

        when(repository.findByIdempotencyKeyForUpdate(anyString()))
                .thenReturn(Optional.of(log));

        var result = service.claim(
                TENANT, APPLICATION, VERSION, WORKER
        );

        assertThat(result.status())
                .isEqualTo(WorkerExecutionLogService.ClaimStatus.BUSY);
    }

    // 5. Đã hết số lần thử

    @Test
    void shouldRequireInterventionAfterThreeAttempts() {
        WorkerExecutionLog log = createLog(
                WorkerExecutionLog.Status.FAILED, 3
        );

        when(repository.findByIdempotencyKeyForUpdate(anyString()))
                .thenReturn(Optional.of(log));

        var result = service.claim(
                TENANT, APPLICATION, VERSION, WORKER
        );

        assertThat(result.status())
                .isEqualTo(
                        WorkerExecutionLogService.ClaimStatus.REQUIRES_INTERVENTION
                );

        assertThat(log.getStatus())
                .isEqualTo(WorkerExecutionLog.Status.REQUIRES_INTERVENTION);

        verify(repository, never()).claimLease(
                anyString(), anyString(),
                any(Instant.class), any(Instant.class)
        );
    }

    // 6. Không claim được lease

    @Test
    void shouldReturnBusyWhenLeaseClaimFails() {
        WorkerExecutionLog log = createLog(
                WorkerExecutionLog.Status.PROCESSING, 0
        );

        when(repository.findByIdempotencyKeyForUpdate(anyString()))
                .thenReturn(Optional.of(log));

        when(repository.claimLease(
                anyString(),
                anyString(),
                any(Instant.class),
                any(Instant.class)
        )).thenReturn(0);

        var result = service.claim(
                TENANT, APPLICATION, VERSION, WORKER
        );

        assertThat(result.status())
                .isEqualTo(WorkerExecutionLogService.ClaimStatus.BUSY);
    }

    // 7. Lần thất bại thứ nhất: retry sau 2 giây

    @Test
    void shouldScheduleTwoSecondRetryAfterFirstFailure() {
        WorkerExecutionLog log = createLog(
                WorkerExecutionLog.Status.PROCESSING, 1
        );

        log.setLeaseToken(LEASE_TOKEN);
        log.setLeaseUntil(Instant.now().plusSeconds(300));

        when(repository.findByIdempotencyKeyForUpdate("key-test"))
                .thenReturn(Optional.of(log));

        when(repository.failLease(
                eq("key-test"),
                eq(LEASE_TOKEN),
                any(),
                anyString(),
                any(Instant.class)
        )).thenReturn(1);

        Instant before = Instant.now();

        var result = service.recordFailure(
                "key-test", LEASE_TOKEN, "AI API unavailable"
        );

        Instant after = Instant.now();

        assertThat(result.updated()).isTrue();
        assertThat(result.requiresIntervention()).isFalse();

        long delay = Duration.between(
                before, result.nextRetryAt()
        ).toMillis();

        assertThat(delay).isBetween(2000L, 2100L);
    }

    // 8. Lần thất bại thứ hai: retry sau 4 giây

    @Test
    void shouldScheduleFourSecondRetryAfterSecondFailure() {
        WorkerExecutionLog log = createLog(
                WorkerExecutionLog.Status.PROCESSING, 2
        );

        log.setLeaseToken(LEASE_TOKEN);
        log.setLeaseUntil(Instant.now().plusSeconds(300));

        when(repository.findByIdempotencyKeyForUpdate("key-test"))
                .thenReturn(Optional.of(log));

        when(repository.failLease(
                eq("key-test"),
                eq(LEASE_TOKEN),
                any(),
                anyString(),
                any(Instant.class)
        )).thenReturn(1);

        Instant before = Instant.now();

        var result = service.recordFailure(
                "key-test", LEASE_TOKEN, "Temporary database error"
        );

        Instant after = Instant.now();

        assertThat(result.updated()).isTrue();
        assertThat(result.requiresIntervention()).isFalse();

        long delay = Duration.between(
                before, result.nextRetryAt()
        ).toMillis();

        assertThat(delay).isBetween(4000L, 4100L);
    }

    // 9. Lần thất bại thứ ba: yêu cầu can thiệp

    @Test
    void shouldRequireInterventionAfterThirdFailure() {
        WorkerExecutionLog log = createLog(
                WorkerExecutionLog.Status.PROCESSING, 3
        );

        log.setLeaseToken(LEASE_TOKEN);
        log.setLeaseUntil(Instant.now().plusSeconds(300));

        when(repository.findByIdempotencyKeyForUpdate("key-test"))
                .thenReturn(Optional.of(log));

        when(repository.failLease(
                eq("key-test"),
                eq(LEASE_TOKEN),
                isNull(),
                anyString(),
                any(Instant.class)
        )).thenReturn(1);

        var result = service.recordFailure(
                "key-test", LEASE_TOKEN, "Third attempt failed"
        );

        assertThat(result.updated()).isTrue();
        assertThat(result.requiresIntervention()).isTrue();
        assertThat(result.nextRetryAt()).isNull();
    }

    // 10. Lease token không đúng

    @Test
    void shouldNotRecordFailureWhenLeaseTokenDoesNotMatch() {
        WorkerExecutionLog log = createLog(
                WorkerExecutionLog.Status.PROCESSING, 1
        );

        log.setLeaseToken("correct-token");

        when(repository.findByIdempotencyKeyForUpdate("key-test"))
                .thenReturn(Optional.of(log));

        var result = service.recordFailure(
                "key-test", "wrong-token", "Test error"
        );

        assertThat(result.updated()).isFalse();

        verify(repository, never()).failLease(
                anyString(), anyString(),
                any(), anyString(), any(Instant.class)
        );
    }

    // 11. Không tìm thấy execution log

    @Test
    void shouldReturnNotUpdatedWhenExecutionLogDoesNotExist() {
        when(repository.findByIdempotencyKeyForUpdate("missing-key"))
                .thenReturn(Optional.empty());

        var result = service.recordFailure(
                "missing-key", LEASE_TOKEN, "Test error"
        );

        assertThat(result.updated()).isFalse();
        assertThat(result.attemptCount()).isZero();
        assertThat(result.nextRetryAt()).isNull();
    }

    // 12. Giới hạn độ dài error message

    @Test
    void shouldTruncateErrorMessageToTwoThousandCharacters() {
        WorkerExecutionLog log = createLog(
                WorkerExecutionLog.Status.PROCESSING, 1
        );

        log.setLeaseToken(LEASE_TOKEN);
        log.setLeaseUntil(Instant.now().plusSeconds(300));

        when(repository.findByIdempotencyKeyForUpdate("key-test"))
                .thenReturn(Optional.of(log));

        when(repository.failLease(
                eq("key-test"),
                eq(LEASE_TOKEN),
                any(),
                anyString(),
                any(Instant.class)
        )).thenReturn(1);

        String longError = "E".repeat(3000);

        service.recordFailure(
                "key-test", LEASE_TOKEN, longError
        );

        ArgumentCaptor<String> errorCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(repository).failLease(
                eq("key-test"),
                eq(LEASE_TOKEN),
                any(),
                errorCaptor.capture(),
                any(Instant.class)
        );

        assertThat(errorCaptor.getValue()).hasSize(2000);
    }

    // 13. Validate dữ liệu đầu vào

    @Test
    void shouldRejectInvalidClaimInput() {
        assertThatThrownBy(() ->
                service.claim(null, APPLICATION, VERSION, WORKER)
        ).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() ->
                service.claim(TENANT, "", VERSION, WORKER)
        ).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() ->
                service.claim(TENANT, APPLICATION, 0, WORKER)
        ).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() ->
                service.claim(TENANT, APPLICATION, VERSION, "")
        ).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRejectInvalidFailureInput() {
        assertThatThrownBy(() ->
                service.recordFailure(null, LEASE_TOKEN, "Error")
        ).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() ->
                service.recordFailure("key-test", "", "Error")
        ).isInstanceOf(IllegalArgumentException.class);
    }

    // 14. Idempotency key phải ổn định với cùng một identity

    @Test
    void shouldGenerateSameIdempotencyKeyForSameExecutionIdentity() {
        WorkerExecutionLog log1 = createLog(
                WorkerExecutionLog.Status.PROCESSING, 0
        );

        WorkerExecutionLog log2 = createLog(
                WorkerExecutionLog.Status.PROCESSING, 0
        );

        when(repository.findByIdempotencyKeyForUpdate(anyString()))
                .thenReturn(Optional.of(log1), Optional.of(log2));

        when(repository.claimLease(
                anyString(),
                anyString(),
                any(Instant.class),
                any(Instant.class)
        )).thenReturn(1);

        var first = service.claim(
                TENANT, APPLICATION, VERSION, WORKER
        );

        var second = service.claim(
                TENANT, APPLICATION, VERSION, WORKER
        );

        assertThat(first.idempotencyKey())
                .isEqualTo(second.idempotencyKey());
    }
    @Test
    void shouldNotRecordFailureWhenLeaseHasExpired() {
        WorkerExecutionLog log = createLog(
                WorkerExecutionLog.Status.PROCESSING, 1
        );

        log.setLeaseToken(LEASE_TOKEN);
        log.setLeaseUntil(Instant.now().minusSeconds(10));

        when(repository.findByIdempotencyKeyForUpdate("key-test"))
                .thenReturn(Optional.of(log));

        var result = service.recordFailure(
                "key-test",
                LEASE_TOKEN,
                "Worker failed after lease expiration"
        );

        assertThat(result.updated()).isFalse();

        verify(repository, never()).failLease(
                anyString(),
                anyString(),
                any(),
                anyString(),
                any(Instant.class)
        );
    }
}

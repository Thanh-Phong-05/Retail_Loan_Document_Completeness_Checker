package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.models.WorkerExecutionLog;
import com.example.retail_loan_document_completeness_checker.repositories.WorkerExecutionLogRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "app.camunda.enabled=false",
        "spring.jpa.hibernate.ddl-auto=none"
})
@ActiveProfiles("worker-sqlserver-it")
@EnabledIfEnvironmentVariable(
        named = "WORKER_SQLSERVER_IT_ENABLED",
        matches = "true"
)
class WorkerExecutionLogSqlServerIT {

    private static final String JDBC_URL =
            "jdbc:sqlserver://localhost:1433;"
                    + "databaseName=RetailLoanWorkerIT;"
                    + "encrypt=true;"
                    + "trustServerCertificate=true;"
                    + "integratedSecurity=true";

    @Autowired
    private WorkerExecutionLogRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<String> createdKeys = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (String key : createdKeys) {
            jdbcTemplate.update(
                    "DELETE FROM dbo.WorkerExecutionLogs WHERE idempotency_key = ?",
                    key
            );
        }
        createdKeys.clear();
    }

    @Test
    void connectsToIsolatedDatabaseAndReadsWorkerExecutionLogs() throws SQLException {
        try (Connection connection = DriverManager.getConnection(JDBC_URL);
             Statement statement = connection.createStatement();
             ResultSet databaseResult = statement.executeQuery("SELECT DB_NAME()")) {

            assertThat(databaseResult.next()).isTrue();
            assertThat(databaseResult.getString(1))
                    .isEqualTo("RetailLoanWorkerIT");

            try (ResultSet tableResult = statement.executeQuery(
                    "SELECT COUNT(*) FROM dbo.WorkerExecutionLogs")) {

                assertThat(tableResult.next()).isTrue();
                assertThat(tableResult.getInt(1))
                        .isGreaterThanOrEqualTo(0);
            }
        }
    }

    @Test
    void rejectsDuplicateIdempotencyKeyAndRollsBackTestData() throws SQLException {
        String executionId = UUID.randomUUID().toString();
        String duplicateExecutionId = UUID.randomUUID().toString();
        String idempotencyKey = "it-" + UUID.randomUUID();

        try (Connection connection = DriverManager.getConnection(JDBC_URL)) {
            connection.setAutoCommit(false);

            try {
                insertLog(connection, executionId, idempotencyKey);

                SQLException duplicateError = null;

                try {
                    insertLog(connection, duplicateExecutionId, idempotencyKey);
                } catch (SQLException exception) {
                    duplicateError = exception;
                }

                assertThat(duplicateError != null)
                        .as("SQL Server must reject a duplicate idempotency_key")
                        .isTrue();

                assertThat(duplicateError.getErrorCode())
                        .isIn(2601, 2627);
            } finally {
                connection.rollback();
            }
        }

        try (Connection connection = DriverManager.getConnection(JDBC_URL);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT COUNT(*) FROM dbo.WorkerExecutionLogs WHERE idempotency_key = ?")) {

            statement.setString(1, idempotencyKey);

            try (ResultSet result = statement.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getInt(1))
                        .as("Test data must be removed by rollback")
                        .isZero();
            }
        }
    }

    @Test
    void shouldClaimLeaseOnlyOnceWhileLeaseIsActive() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        String key = createExecution(WorkerExecutionLog.Status.PROCESSING, 0, null);

        int firstClaim = repository.claimLease(
                key,
                UUID.randomUUID().toString(),
                now.plus(10, ChronoUnit.MINUTES),
                now
        );

        int secondClaim = repository.claimLease(
                key,
                UUID.randomUUID().toString(),
                now.plus(11, ChronoUnit.MINUTES),
                now.plusSeconds(1)
        );

        assertThat(firstClaim).isEqualTo(1);
        assertThat(secondClaim).isZero();

        WorkerExecutionLog saved = repository.findByIdempotencyKey(key)
                .orElseThrow();

        assertThat(saved.getAttemptCount()).isEqualTo(1);
        assertThat(saved.getStatus()).isEqualTo(WorkerExecutionLog.Status.PROCESSING);
    }

    @Test
    void shouldAllowClaimAfterLeaseExpires() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        String key = createExecution(WorkerExecutionLog.Status.PROCESSING, 0, null);

        String firstToken = UUID.randomUUID().toString();
        String secondToken = UUID.randomUUID().toString();

        int firstClaim = repository.claimLease(
                key,
                firstToken,
                now.plus(10, ChronoUnit.MINUTES),
                now
        );

        int claimBeforeExpiry = repository.claimLease(
                key,
                secondToken,
                now.plus(20, ChronoUnit.MINUTES),
                now.plus(5, ChronoUnit.MINUTES)
        );

        int claimAfterExpiry = repository.claimLease(
                key,
                secondToken,
                now.plus(20, ChronoUnit.MINUTES),
                now.plus(11, ChronoUnit.MINUTES)
        );

        assertThat(firstClaim).isEqualTo(1);
        assertThat(claimBeforeExpiry).isZero();
        assertThat(claimAfterExpiry).isEqualTo(1);

        WorkerExecutionLog saved = repository.findByIdempotencyKey(key)
                .orElseThrow();

        assertThat(saved.getLeaseToken()).isEqualTo(secondToken);
        assertThat(saved.getAttemptCount()).isEqualTo(2);
    }

    @Test
    void shouldRejectCompletionWithWrongLeaseToken() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        String key = createExecution(WorkerExecutionLog.Status.PROCESSING, 0, null);
        String correctToken = UUID.randomUUID().toString();

        int claim = repository.claimLease(
                key,
                correctToken,
                now.plus(10, ChronoUnit.MINUTES),
                now
        );

        int completed = repository.completeLease(
                key,
                UUID.randomUUID().toString(),
                "{\"result\":\"should-not-be-saved\"}",
                now.plusSeconds(1)
        );

        WorkerExecutionLog saved = repository.findByIdempotencyKey(key)
                .orElseThrow();

        assertThat(claim).isEqualTo(1);
        assertThat(completed).isZero();
        assertThat(saved.getStatus()).isEqualTo(WorkerExecutionLog.Status.PROCESSING);
        assertThat(saved.getResultPayload()).isNull();
        assertThat(saved.getLeaseToken()).isEqualTo(correctToken);
    }

    @Test
    void shouldPersistCompletedResultWithCorrectLeaseToken() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        String key = createExecution(WorkerExecutionLog.Status.PROCESSING, 0, null);
        String token = UUID.randomUUID().toString();
        String payload = "{\"applicationId\":\"IT-APP\",\"status\":\"VALID\"}";

        int claim = repository.claimLease(
                key,
                token,
                now.plus(10, ChronoUnit.MINUTES),
                now
        );

        int completed = repository.completeLease(
                key,
                token,
                payload,
                now.plusSeconds(1)
        );

        WorkerExecutionLog saved = repository.findByIdempotencyKey(key)
                .orElseThrow();

        assertThat(claim).isEqualTo(1);
        assertThat(completed).isEqualTo(1);
        assertThat(saved.getStatus()).isEqualTo(WorkerExecutionLog.Status.COMPLETED);
        assertThat(saved.getResultPayload()).isEqualTo(payload);
        assertThat(saved.getLeaseToken()).isNull();
        assertThat(saved.getLeaseUntil()).isNull();
        assertThat(saved.getCompletedAt()).isNotNull();
    }

    @Test
    void shouldScheduleRetryAfterFirstFailure() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Instant retryAt = now.plusSeconds(2);
        String key = createExecution(WorkerExecutionLog.Status.PROCESSING, 0, null);
        String token = UUID.randomUUID().toString();

        int claim = repository.claimLease(
                key,
                token,
                now.plus(10, ChronoUnit.MINUTES),
                now
        );

        int failed = repository.failLease(
                key,
                token,
                retryAt,
                "Simulated AI service failure",
                now.plusSeconds(1)
        );

        WorkerExecutionLog saved = repository.findByIdempotencyKey(key)
                .orElseThrow();

        assertThat(claim).isEqualTo(1);
        assertThat(failed).isEqualTo(1);
        assertThat(saved.getStatus()).isEqualTo(WorkerExecutionLog.Status.FAILED);
        assertThat(saved.getAttemptCount()).isEqualTo(1);
        assertThat(saved.getNextRetryAt()).isNotNull();
        assertThat(saved.getLastError()).isEqualTo("Simulated AI service failure");
        assertThat(saved.getLeaseToken()).isNull();
    }

    @Test
    void shouldRequireInterventionAfterThirdFailure() {
        Instant firstAttempt = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        String key = createExecution(WorkerExecutionLog.Status.PROCESSING, 0, null);

        String firstToken = UUID.randomUUID().toString();
        String secondToken = UUID.randomUUID().toString();
        String thirdToken = UUID.randomUUID().toString();

        int firstClaim = repository.claimLease(
                key,
                firstToken,
                firstAttempt.plus(10, ChronoUnit.MINUTES),
                firstAttempt
        );

        int firstFailure = repository.failLease(
                key,
                firstToken,
                firstAttempt.plusSeconds(2),
                "First failure",
                firstAttempt.plusSeconds(1)
        );

        Instant secondAttempt = firstAttempt.plusSeconds(3);

        int secondClaim = repository.claimLease(
                key,
                secondToken,
                secondAttempt.plus(10, ChronoUnit.MINUTES),
                secondAttempt
        );

        int secondFailure = repository.failLease(
                key,
                secondToken,
                secondAttempt.plusSeconds(4),
                "Second failure",
                secondAttempt.plusSeconds(1)
        );

        Instant thirdAttempt = secondAttempt.plusSeconds(5);

        int thirdClaim = repository.claimLease(
                key,
                thirdToken,
                thirdAttempt.plus(10, ChronoUnit.MINUTES),
                thirdAttempt
        );

        int thirdFailure = repository.failLease(
                key,
                thirdToken,
                thirdAttempt.plusSeconds(8),
                "Third failure",
                thirdAttempt.plusSeconds(1)
        );

        WorkerExecutionLog saved = repository.findByIdempotencyKey(key)
                .orElseThrow();

        assertThat(firstClaim).isEqualTo(1);
        assertThat(firstFailure).isEqualTo(1);
        assertThat(secondClaim).isEqualTo(1);
        assertThat(secondFailure).isEqualTo(1);
        assertThat(thirdClaim).isEqualTo(1);
        assertThat(thirdFailure).isEqualTo(1);

        assertThat(saved.getAttemptCount()).isEqualTo(3);
        assertThat(saved.getStatus())
                .isEqualTo(WorkerExecutionLog.Status.REQUIRES_INTERVENTION);
        assertThat(saved.getNextRetryAt()).isNull();
        assertThat(saved.getLeaseToken()).isNull();
    }

    @Test
    void shouldNotClaimWhenRetryTimeHasNotArrived() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        String key = createExecution(
                WorkerExecutionLog.Status.FAILED,
                1,
                now.plusSeconds(30)
        );

        int claim = repository.claimLease(
                key,
                UUID.randomUUID().toString(),
                now.plus(10, ChronoUnit.MINUTES),
                now
        );

        WorkerExecutionLog saved = repository.findByIdempotencyKey(key)
                .orElseThrow();

        assertThat(claim).isZero();
        assertThat(saved.getStatus()).isEqualTo(WorkerExecutionLog.Status.FAILED);
        assertThat(saved.getAttemptCount()).isEqualTo(1);
    }

    @Test
    void shouldAllowClaimWhenRetryTimeHasArrived() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Instant retryAt = now.plusSeconds(30);

        String key = createExecution(
                WorkerExecutionLog.Status.FAILED,
                1,
                retryAt
        );

        String retryToken = UUID.randomUUID().toString();

        int claim = repository.claimLease(
                key,
                retryToken,
                retryAt.plus(10, ChronoUnit.MINUTES),
                retryAt
        );

        WorkerExecutionLog saved = repository.findByIdempotencyKey(key)
                .orElseThrow();

        assertThat(claim).isEqualTo(1);
        assertThat(saved.getStatus())
                .isEqualTo(WorkerExecutionLog.Status.PROCESSING);
        assertThat(saved.getLeaseToken()).isEqualTo(retryToken);
        assertThat(saved.getAttemptCount()).isEqualTo(2);
        assertThat(saved.getNextRetryAt()).isNull();
    }

    @Test
    void shouldAllowOnlyOneWorkerToClaimLeaseConcurrently() throws Exception {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        String key = createExecution(
                WorkerExecutionLog.Status.PROCESSING,
                0,
                null
        );

        String workerAToken = UUID.randomUUID().toString();
        String workerBToken = UUID.randomUUID().toString();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<Integer> workerA = executor.submit(() -> {
                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Worker A timed out waiting for concurrent start."
                    );
                }

                return repository.claimLease(
                        key,
                        workerAToken,
                        now.plus(10, ChronoUnit.MINUTES),
                        now
                );
            });

            Future<Integer> workerB = executor.submit(() -> {
                ready.countDown();

                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Worker B timed out waiting for concurrent start."
                    );
                }

                return repository.claimLease(
                        key,
                        workerBToken,
                        now.plus(10, ChronoUnit.MINUTES),
                        now
                );
            });

            assertThat(ready.await(10, TimeUnit.SECONDS))
                    .as("Both workers must be ready before starting")
                    .isTrue();

            start.countDown();

            int workerAClaim = workerA.get(20, TimeUnit.SECONDS);
            int workerBClaim = workerB.get(20, TimeUnit.SECONDS);

            WorkerExecutionLog saved = repository.findByIdempotencyKey(key)
                    .orElseThrow();

            assertThat(workerAClaim + workerBClaim).isEqualTo(1);

            assertThat(List.of(workerAClaim, workerBClaim))
                    .containsExactlyInAnyOrder(0, 1);

            assertThat(saved.getAttemptCount()).isEqualTo(1);

            assertThat(saved.getStatus())
                    .isEqualTo(WorkerExecutionLog.Status.PROCESSING);

            assertThat(saved.getLeaseToken())
                    .isIn(workerAToken, workerBToken);

        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS))
                    .isTrue();
        }
    }

    private String createExecution(
            WorkerExecutionLog.Status status,
            int attemptCount,
            Instant nextRetryAt
    ) {
        String key = "it-" + UUID.randomUUID();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        WorkerExecutionLog log = new WorkerExecutionLog();
        log.setExecutionId(UUID.randomUUID().toString());
        log.setIdempotencyKey(key);
        log.setTenantId("IT-TENANT");
        log.setApplicationId("IT-APP");
        log.setDossierVersion(1);
        log.setWorkerType("ocr-check");
        log.setStatus(status);
        log.setAttemptCount(attemptCount);
        log.setNextRetryAt(nextRetryAt);
        log.setCreatedAt(now);
        log.setUpdatedAt(now);

        createdKeys.add(key);
        repository.saveAndFlush(log);

        return key;
    }

    private static void insertLog(
            Connection connection,
            String executionId,
            String idempotencyKey
    ) throws SQLException {

        String sql = """
                INSERT INTO dbo.WorkerExecutionLogs (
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
                    ?, ?, 'IT-TENANT', 'IT-APP', 1,
                    'ocr-check', 'PROCESSING', 0,
                    SYSDATETIMEOFFSET(), SYSDATETIMEOFFSET()
                )
                """;

        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, executionId);
            statement.setString(2, idempotencyKey);
            statement.executeUpdate();
        }
    }

    @Test
    void shouldRejectFailureFromOldWorkerAfterNewWorkerClaimsLease() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        String key = createExecution(
                WorkerExecutionLog.Status.PROCESSING, 0, null
        );

        String workerAToken = UUID.randomUUID().toString();
        String workerBToken = UUID.randomUUID().toString();

        Instant workerALeaseUntil = now.plus(10, ChronoUnit.MINUTES);

        // Worker A nhận lease đầu tiên.
        int workerAClaim = repository.claimLease(
                key,
                workerAToken,
                workerALeaseUntil,
                now
        );

        // Worker A hết lease, Worker B nhận lease mới.
        Instant workerBAttemptTime = now.plus(11, ChronoUnit.MINUTES);
        Instant workerBLeaseUntil = workerBAttemptTime.plus(10, ChronoUnit.MINUTES);

        int workerBClaim = repository.claimLease(
                key,
                workerBToken,
                workerBLeaseUntil,
                workerBAttemptTime
        );

        // Worker A chạy muộn và cố ghi nhận lỗi bằng token cũ.
        int workerAFailure = repository.failLease(
                key,
                workerAToken,
                workerBAttemptTime.plusSeconds(2),
                "Late failure from old Worker A",
                workerBAttemptTime.plusSeconds(1)
        );

        WorkerExecutionLog saved = repository.findByIdempotencyKey(key)
                .orElseThrow();

        assertThat(workerAClaim).isEqualTo(1);
        assertThat(workerBClaim).isEqualTo(1);
        assertThat(workerAFailure).isZero();

        // Worker B vẫn giữ quyền xử lý.
        assertThat(saved.getStatus())
                .isEqualTo(WorkerExecutionLog.Status.PROCESSING);
        assertThat(saved.getLeaseToken()).isEqualTo(workerBToken);
        assertThat(saved.getLeaseUntil()).isEqualTo(workerBLeaseUntil);

        // Worker A không được ghi lỗi hoặc lên lịch retry.
        assertThat(saved.getLastError()).isNull();
        assertThat(saved.getNextRetryAt()).isNull();

        // Đã có hai lần nhận lease.
        assertThat(saved.getAttemptCount()).isEqualTo(2);
    }


    @Test
    void shouldRejectFailureWhenLeaseHasExpired() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        String key = createExecution(
                WorkerExecutionLog.Status.PROCESSING, 0, null
        );

        String token = UUID.randomUUID().toString();
        Instant leaseUntil = now.plus(10, ChronoUnit.MINUTES);

        int claim = repository.claimLease(
                key,
                token,
                leaseUntil,
                now
        );

        // Giả lập Worker báo lỗi sau khi lease đã hết hạn.
        Instant failureTime = now.plus(11, ChronoUnit.MINUTES);

        int failed = repository.failLease(
                key,
                token,
                failureTime.plusSeconds(2),
                "Late failure from expired Worker",
                failureTime
        );

        WorkerExecutionLog saved = repository.findByIdempotencyKey(key)
                .orElseThrow();

        assertThat(claim).isEqualTo(1);
        assertThat(failed).isZero();

        // Bản ghi phải giữ nguyên trạng thái PROCESSING.
        assertThat(saved.getStatus())
                .isEqualTo(WorkerExecutionLog.Status.PROCESSING);

        // Lease token và thời điểm hết hạn không bị thay đổi.
        assertThat(saved.getLeaseToken()).isEqualTo(token);
        assertThat(saved.getLeaseUntil()).isEqualTo(leaseUntil);

        // Không được ghi nhận lỗi hoặc lịch retry.
        assertThat(saved.getLastError()).isNull();
        assertThat(saved.getNextRetryAt()).isNull();
    }

}
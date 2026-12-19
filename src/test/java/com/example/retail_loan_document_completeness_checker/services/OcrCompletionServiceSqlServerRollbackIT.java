
package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeResponse;
import com.example.retail_loan_document_completeness_checker.dto.OcrFileResult;
import com.example.retail_loan_document_completeness_checker.dto.OcrPageResult;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Value;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(
        named = "OCR_WORKER_SQLSERVER_ROLLBACK_IT_ENABLED",
        matches = "true"
)
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "app.camunda.enabled=false"
})
@ActiveProfiles("ocr-worker-sqlserver-it")
class OcrCompletionServiceSqlServerRollbackIT {

    @Value("${spring.datasource.url}")
    private String jdbcUrl;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OcrCompletionService completionService;

    @Test
    void shouldRollbackOcrResultsWhenExecutionLeaseCannotBeCompleted() {

        String applicationId = "ROLLBACK-" + UUID.randomUUID();
        String dossierVersionId = UUID.randomUUID().toString();
        String fileId = UUID.randomUUID().toString();

        String executionId = UUID.randomUUID().toString();
        String idempotencyKey = "ocr-check:" + UUID.randomUUID();

        String actualLeaseToken = UUID.randomUUID().toString();
        String wrongLeaseToken = UUID.randomUUID().toString();

        String originalHash = "0".repeat(64);

        Instant now = Instant.now();

        try {
            // 1. Tạo Application
            jdbc.update("""
                    INSERT INTO dbo.applications (
                        application_id,
                        product_type,
                        applicant_name,
                        completeness_status,
                        ai_auto_approve_blocked
                    )
                    VALUES (?, ?, ?, ?, ?)
                    """,
                    applicationId,
                    "UNSECURED_SALARIED_LOAN",
                    "Rollback Integration Test",
                    "INCOMPLETE",
                    false
            );

            // 2. Tạo DossierVersion
            jdbc.update("""
                    INSERT INTO dbo.dossier_versions (
                        dossier_version_id,
                        version_number,
                        created_at,
                        application_id
                    )
                    VALUES (?, ?, ?, ?)
                    """,
                    dossierVersionId,
                    1,
                    Timestamp.from(now),
                    applicationId
            );

            // 3. Tạo DocumentFile
            jdbc.update("""
                    INSERT INTO dbo.document_files (
                        file_id,
                        dossier_version_id,
                        doc_type,
                        file_name,
                        stored_file_name,
                        storage_path,
                        content_type,
                        file_size,
                        file_hash_sha256,
                        status,
                        page_count
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    fileId,
                    dossierVersionId,
                    "UNKNOWN",
                    "rollback.pdf",
                    "rollback-stored.pdf",
                    "test/rollback.pdf",
                    "application/pdf",
                    100L,
                    originalHash,
                    "PENDING",
                    0
            );

            // 4. Tạo WorkerExecutionLog đang PROCESSING
            jdbc.update("""
                    INSERT INTO dbo.WorkerExecutionLogs (
                        execution_id,
                        idempotency_key,
                        tenant_id,
                        application_id,
                        dossier_version,
                        worker_type,
                        status,
                        attempt_count,
                        lease_token,
                        lease_until,
                        created_at,
                        updated_at
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    executionId,
                    idempotencyKey,
                    "TEST_TENANT",
                    applicationId,
                    1L,
                    "ocr-check",
                    "PROCESSING",
                    1,
                    actualLeaseToken,
                    Timestamp.from(now.plusSeconds(600)),
                    Timestamp.from(now),
                    Timestamp.from(now)
            );

            // 5. Tạo kết quả OCR hợp lệ
            OcrAnalyzeResponse response = new OcrAnalyzeResponse(
                    applicationId,
                    1,
                    List.of(
                            new OcrFileResult(
                                    fileId,
                                    "rollback.pdf",
                                    "a".repeat(64),
                                    "VALID",
                                    null,
                                    1,
                                    "OCR rollback test",
                                    List.of(
                                            new OcrPageResult(
                                                    1,
                                                    "NATIONAL_ID",
                                                    0.95,
                                                    List.of("national id"),
                                                    true,
                                                    false
                                            )
                                    ),
                                    null
                            )
                    )
            );

            // 6. Truyền leaseToken sai để buộc completeLease thất bại
            assertThatThrownBy(() ->
                    completionService.saveResultsAndComplete(
                            response,
                            applicationId,
                            1,
                            idempotencyKey,
                            wrongLeaseToken,
                            application -> Map.of(
                                    "nationalIdStatus", "VALID"
                            )
                    )
            ).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(
                            "Cannot complete worker execution lease"
                    );

            // 7. Kiểm tra CompletenessResults đã rollback
            Integer resultCount = jdbc.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM dbo.completeness_results
                    WHERE file_id = ?
                    """,
                    Integer.class,
                    fileId
            );

            assertThat(resultCount).isZero();

            // 8. Kiểm tra DocumentFile trở về dữ liệu ban đầu
            Map<String, Object> document = jdbc.queryForMap(
                    """
                    SELECT doc_type, status, file_hash_sha256,
                           page_count, page_anchor
                    FROM dbo.document_files
                    WHERE file_id = ?
                    """,
                    fileId
            );

            assertThat(document.get("doc_type")).isEqualTo("UNKNOWN");
            assertThat(document.get("status")).isEqualTo("PENDING");
            assertThat(document.get("file_hash_sha256"))
                    .isEqualTo(originalHash);
            assertThat(((Number) document.get("page_count")).intValue())
                    .isZero();
            assertThat(document.get("page_anchor")).isNull();

            // 9. Kiểm tra Application trở về dữ liệu ban đầu
            Map<String, Object> application = jdbc.queryForMap(
                    """
                    SELECT completeness_status, ai_auto_approve_blocked
                    FROM dbo.applications
                    WHERE application_id = ?
                    """,
                    applicationId
            );

            assertThat(application.get("completeness_status"))
                    .isEqualTo("INCOMPLETE");
            assertThat(application.get("ai_auto_approve_blocked"))
                    .isEqualTo(false);

            // 10. WorkerExecutionLog vẫn PROCESSING
            Map<String, Object> executionLog = jdbc.queryForMap(
                    """
                    SELECT status, result_payload, lease_token
                    FROM dbo.WorkerExecutionLogs
                    WHERE idempotency_key = ?
                    """,
                    idempotencyKey
            );

            assertThat(executionLog.get("status"))
                    .isEqualTo("PROCESSING");
            assertThat(executionLog.get("result_payload")).isNull();
            assertThat(executionLog.get("lease_token"))
                    .isEqualTo(actualLeaseToken);

        } finally {

            // 11. Dọn dữ liệu kiểm thử theo thứ tự khóa ngoại
            jdbc.update(
                    "DELETE FROM dbo.completeness_results WHERE file_id = ?",
                    fileId
            );

            jdbc.update(
                    "DELETE FROM dbo.document_files WHERE file_id = ?",
                    fileId
            );

            jdbc.update(
                    "DELETE FROM dbo.dossier_versions WHERE dossier_version_id = ?",
                    dossierVersionId
            );

            jdbc.update(
                    "DELETE FROM dbo.applications WHERE application_id = ?",
                    applicationId
            );

            jdbc.update(
                    "DELETE FROM dbo.WorkerExecutionLogs WHERE idempotency_key = ?",
                    idempotencyKey
            );
        }
    }

    @Test
    void shouldCommitOcrResultsAndExecutionLogAtomically() {

        String applicationId = "COMMIT-" + UUID.randomUUID();
        String dossierVersionId = UUID.randomUUID().toString();
        String fileId = UUID.randomUUID().toString();

        String executionId = UUID.randomUUID().toString();
        String idempotencyKey = "ocr-check:" + UUID.randomUUID();
        String leaseToken = UUID.randomUUID().toString();

        Instant now = Instant.now();
        String resultHash = "a".repeat(64);

        try {
            // 1. Create Application
            jdbc.update("""
                INSERT INTO dbo.applications (
                    application_id,
                    product_type,
                    applicant_name,
                    completeness_status,
                    ai_auto_approve_blocked
                )
                VALUES (?, ?, ?, ?, ?)
                """,
                    applicationId,
                    "UNSECURED_SALARIED_LOAN",
                    "Commit Integration Test",
                    "INCOMPLETE",
                    false
            );

            // 2. Create DossierVersion
            jdbc.update("""
                INSERT INTO dbo.dossier_versions (
                    dossier_version_id,
                    version_number,
                    created_at,
                    application_id
                )
                VALUES (?, ?, ?, ?)
                """,
                    dossierVersionId,
                    1,
                    Timestamp.from(now),
                    applicationId
            );

            // 3. Create DocumentFile
            jdbc.update("""
                INSERT INTO dbo.document_files (
                    file_id,
                    dossier_version_id,
                    doc_type,
                    file_name,
                    stored_file_name,
                    storage_path,
                    content_type,
                    file_size,
                    file_hash_sha256,
                    status,
                    page_count
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                    fileId,
                    dossierVersionId,
                    "UNKNOWN",
                    "commit.pdf",
                    "commit-stored.pdf",
                    "test/commit.pdf",
                    "application/pdf",
                    100L,
                    "0".repeat(64),
                    "PENDING",
                    0
            );

            // 4. Create PROCESSING execution log
            jdbc.update("""
                INSERT INTO dbo.WorkerExecutionLogs (
                    execution_id,
                    idempotency_key,
                    tenant_id,
                    application_id,
                    dossier_version,
                    worker_type,
                    status,
                    attempt_count,
                    lease_token,
                    lease_until,
                    created_at,
                    updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                    executionId,
                    idempotencyKey,
                    "TEST_TENANT",
                    applicationId,
                    1L,
                    "ocr-check",
                    "PROCESSING",
                    1,
                    leaseToken,
                    Timestamp.from(now.plusSeconds(600)),
                    Timestamp.from(now),
                    Timestamp.from(now)
            );

            // 5. Valid OCR response
            OcrAnalyzeResponse response = new OcrAnalyzeResponse(
                    applicationId,
                    1,
                    List.of(
                            new OcrFileResult(
                                    fileId,
                                    "commit.pdf",
                                    resultHash,
                                    "VALID",
                                    null,
                                    1,
                                    "OCR commit test",
                                    List.of(
                                            new OcrPageResult(
                                                    1,
                                                    "NATIONAL_ID",
                                                    0.95,
                                                    List.of("national id"),
                                                    true,
                                                    false
                                            )
                                    ),
                                    null
                            )
                    )
            );

            // 6. Complete with the correct lease token
            Map<String, Object> variables =
                    completionService.saveResultsAndComplete(
                            response,
                            applicationId,
                            1,
                            idempotencyKey,
                            leaseToken,
                            application -> Map.of(
                                    "nationalIdStatus", "VALID"
                            )
                    );

            // 7. Verify returned DMN variables
            assertThat(variables)
                    .containsEntry("nationalIdStatus", "VALID");

            // 8. Verify OCR result was committed
            Integer resultCount = jdbc.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM dbo.completeness_results
                    WHERE file_id = ?
                    """,
                    Integer.class,
                    fileId
            );

            assertThat(resultCount).isEqualTo(1);

            // 9. Verify DocumentFile was updated
            Map<String, Object> document = jdbc.queryForMap(
                    """
                    SELECT doc_type, status, file_hash_sha256,
                           page_count, page_anchor
                    FROM dbo.document_files
                    WHERE file_id = ?
                    """,
                    fileId
            );

            assertThat(document.get("doc_type")).isEqualTo("NATIONAL_ID");
            assertThat(document.get("status")).isEqualTo("VALID");
            assertThat(document.get("file_hash_sha256"))
                    .isEqualTo(resultHash);
            assertThat(((Number) document.get("page_count")).intValue())
                    .isEqualTo(1);
            assertThat(((Number) document.get("page_anchor")).intValue())
                    .isEqualTo(1);

            // 10. Verify Application was updated
            Map<String, Object> application = jdbc.queryForMap(
                    """
                    SELECT completeness_status, ai_auto_approve_blocked
                    FROM dbo.applications
                    WHERE application_id = ?
                    """,
                    applicationId
            );

            assertThat(application.get("completeness_status"))
                    .isEqualTo("REVIEW_NEEDED");
            assertThat(application.get("ai_auto_approve_blocked"))
                    .isEqualTo(true);

            // 11. Verify WorkerExecutionLog was completed
            Map<String, Object> executionLog = jdbc.queryForMap(
                    """
                    SELECT status, result_payload, lease_token, completed_at
                    FROM dbo.WorkerExecutionLogs
                    WHERE idempotency_key = ?
                    """,
                    idempotencyKey
            );

            assertThat(executionLog.get("status")).isEqualTo("COMPLETED");
            assertThat(executionLog.get("result_payload"))
                    .asString()
                    .contains("nationalIdStatus")
                    .contains("VALID");
            assertThat(executionLog.get("lease_token")).isNull();
            assertThat(executionLog.get("completed_at")).isNotNull();

        } finally {
            // 12. Cleanup test data
            jdbc.update(
                    "DELETE FROM dbo.completeness_results WHERE file_id = ?",
                    fileId
            );

            jdbc.update(
                    "DELETE FROM dbo.document_files WHERE file_id = ?",
                    fileId
            );

            jdbc.update(
                    "DELETE FROM dbo.dossier_versions WHERE dossier_version_id = ?",
                    dossierVersionId
            );

            jdbc.update(
                    "DELETE FROM dbo.applications WHERE application_id = ?",
                    applicationId
            );

            jdbc.update(
                    "DELETE FROM dbo.WorkerExecutionLogs WHERE idempotency_key = ?",
                    idempotencyKey
            );
        }
    }

    @Test
    void shouldRollbackUncommittedChangesWhenWorkerJvmCrashes() throws Exception {

        String applicationId = "CRASH-" + UUID.randomUUID();
        String executionId = UUID.randomUUID().toString();
        String idempotencyKey = "ocr-crash:" + UUID.randomUUID();
        String leaseToken = UUID.randomUUID().toString();

        Instant now = Instant.now();

        Process child = null;
        Path outputFile = null;

        try {
            // 1. Create an isolated PROCESSING execution log.
            jdbc.update("""
                INSERT INTO dbo.WorkerExecutionLogs (
                    execution_id,
                    idempotency_key,
                    tenant_id,
                    application_id,
                    dossier_version,
                    worker_type,
                    status,
                    attempt_count,
                    lease_token,
                    lease_until,
                    created_at,
                    updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                    executionId,
                    idempotencyKey,
                    "TEST_TENANT",
                    applicationId,
                    1L,
                    "ocr-check",
                    "PROCESSING",
                    1,
                    leaseToken,
                    Timestamp.from(now.plusSeconds(600)),
                    Timestamp.from(now),
                    Timestamp.from(now)
            );

            // 2. Locate the Java executable and test classpath.
            String javaExecutable = Path.of(
                    System.getProperty("java.home"),
                    "bin",
                    System.getProperty("os.name").toLowerCase().contains("win")
                            ? "java.exe"
                            : "java"
            ).toString();

            String classpath = System.getProperty(
                    "surefire.test.class.path",
                    System.getProperty("java.class.path")
            );

            outputFile = Files.createTempFile(
                    "ocr-worker-crash-",
                    ".log"
            );

            // 3. Start a separate JVM.
            ProcessBuilder processBuilder = new ProcessBuilder(
                    javaExecutable,
                    "-cp",
                    classpath,
                    WorkerTransactionCrashProcess.class.getName(),
                    jdbcUrl,
                    idempotencyKey
            );

            processBuilder.redirectErrorStream(true);
            processBuilder.redirectOutput(outputFile.toFile());

            child = processBuilder.start();

            // 4. Wait for the child JVM to terminate.
            boolean exited = child.waitFor(30, TimeUnit.SECONDS);

            if (!exited) {
                child.destroyForcibly();
                child.waitFor(10, TimeUnit.SECONDS);
            }

            assertThat(exited)
                    .as("Child JVM should terminate within 30 seconds")
                    .isTrue();

            assertThat(child.exitValue())
                    .as("Child JVM should terminate using Runtime.halt(17)")
                    .isEqualTo(17);

            String childOutput = Files.readString(outputFile);

            assertThat(childOutput)
                    .contains("UPDATE_EXECUTED");

            // 5. Verify SQL Server rolled back the uncommitted update.
            Map<String, Object> executionLog = jdbc.queryForMap(
                    """
                    SELECT status, result_payload, lease_token
                    FROM dbo.WorkerExecutionLogs
                    WHERE idempotency_key = ?
                    """,
                    idempotencyKey
            );

            assertThat(executionLog.get("status"))
                    .isEqualTo("PROCESSING");

            assertThat(executionLog.get("result_payload"))
                    .isNull();

            assertThat(executionLog.get("lease_token"))
                    .isEqualTo(leaseToken);

        } finally {

            // 6. Ensure the child process is not left running.
            if (child != null && child.isAlive()) {
                child.destroyForcibly();
                child.waitFor(10, TimeUnit.SECONDS);
            }

            if (outputFile != null) {
                Files.deleteIfExists(outputFile);
            }

            // 7. Cleanup only the isolated test record.
            jdbc.update(
                    "DELETE FROM dbo.WorkerExecutionLogs WHERE idempotency_key = ?",
                    idempotencyKey
            );
        }
    }
    @Test
    void shouldRollbackUncommittedChangesWhenSqlConnectionIsLost() throws Exception {

        String applicationId = "CL-" + UUID.randomUUID().toString().substring(0, 8);
        String executionId = UUID.randomUUID().toString();
        String idempotencyKey = "ocr-connection-loss:" + UUID.randomUUID();
        String leaseToken = UUID.randomUUID().toString();

        Instant now = Instant.now();

        Process child = null;
        Path outputFile = null;

        try {
            // 1. Create an isolated PROCESSING execution log.
            jdbc.update("""
                INSERT INTO dbo.WorkerExecutionLogs (
                    execution_id,
                    idempotency_key,
                    tenant_id,
                    application_id,
                    dossier_version,
                    worker_type,
                    status,
                    attempt_count,
                    lease_token,
                    lease_until,
                    created_at,
                    updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                    executionId,
                    idempotencyKey,
                    "TEST_TENANT",
                    applicationId,
                    1L,
                    "ocr-check",
                    "PROCESSING",
                    1,
                    leaseToken,
                    Timestamp.from(now.plusSeconds(600)),
                    Timestamp.from(now),
                    Timestamp.from(now)
            );

            // 2. Locate Java executable and test classpath.
            String javaExecutable = Path.of(
                    System.getProperty("java.home"),
                    "bin",
                    System.getProperty("os.name").toLowerCase().contains("win")
                            ? "java.exe"
                            : "java"
            ).toString();

            String classpath = System.getProperty(
                    "surefire.test.class.path",
                    System.getProperty("java.class.path")
            );

            outputFile = Files.createTempFile(
                    "ocr-worker-connection-loss-",
                    ".log"
            );

            // 3. Start a separate JVM.
            ProcessBuilder processBuilder = new ProcessBuilder(
                    javaExecutable,
                    "-cp",
                    classpath,
                    WorkerConnectionLossProcess.class.getName(),
                    jdbcUrl,
                    idempotencyKey
            );

            processBuilder.redirectErrorStream(true);
            processBuilder.redirectOutput(outputFile.toFile());

            child = processBuilder.start();

            // 4. Wait for connection-loss simulation to finish.
            boolean exited = child.waitFor(30, TimeUnit.SECONDS);

            if (!exited) {
                child.destroyForcibly();
                child.waitFor(10, TimeUnit.SECONDS);
            }

            assertThat(exited)
                    .as("Child JVM should terminate within 30 seconds")
                    .isTrue();

            assertThat(child.exitValue())
                    .as("Child JVM should exit successfully after connection loss")
                    .isZero();

            String childOutput = Files.readString(outputFile);

            assertThat(childOutput)
                    .contains("UPDATE_EXECUTED")
                    .contains("CONNECTION_ABORTED")
                    .contains("COMMIT_FAILED_AS_EXPECTED");

            // 5. Verify that SQL Server rolled back the uncommitted update.
            Map<String, Object> executionLog = jdbc.queryForMap(
                    """
                    SELECT status, result_payload, lease_token
                    FROM dbo.WorkerExecutionLogs
                    WHERE idempotency_key = ?
                    """,
                    idempotencyKey
            );

            assertThat(executionLog.get("status"))
                    .isEqualTo("PROCESSING");

            assertThat(executionLog.get("result_payload"))
                    .isNull();

            assertThat(executionLog.get("lease_token"))
                    .isEqualTo(leaseToken);

        } finally {

            // 6. Ensure the child process is not left running.
            if (child != null && child.isAlive()) {
                child.destroyForcibly();
                child.waitFor(10, TimeUnit.SECONDS);
            }

            if (outputFile != null) {
                Files.deleteIfExists(outputFile);
            }

            // 7. Cleanup only the isolated test record.
            jdbc.update(
                    "DELETE FROM dbo.WorkerExecutionLogs WHERE idempotency_key = ?",
                    idempotencyKey
            );
        }
    }
}

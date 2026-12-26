package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.example.retail_loan_document_completeness_checker.models.DossierException;
import com.example.retail_loan_document_completeness_checker.repositories.DossierExceptionRepository;
import com.example.retail_loan_document_completeness_checker.services.DossierExpiryScheduler;
import com.example.retail_loan_document_completeness_checker.services.DocumentScanner;
import com.example.retail_loan_document_completeness_checker.services.OcrResultPersistenceService;
import com.example.retail_loan_document_completeness_checker.dto.OcrPageResult;
import com.example.retail_loan_document_completeness_checker.dto.OcrFileResult;
import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeResponse;

import com.example.retail_loan_document_completeness_checker.TestDocuments;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.workers.OcrCheckWorker;
import com.example.retail_loan_document_completeness_checker.services.EvidenceRetentionService;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.exceptions.EvidenceExportException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.json.JsonMapper;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1",
        "app.evidence-export.policy-binding=LENDER_DEFAULT;LOAN;TEST-V1;NATIONAL_ID=R1;LABOR_CONTRACT=R2;BANK_STATEMENT=R3;LOAN_APPLICATION=R4",
        "spring.datasource.url=jdbc:h2:mem:sprint4-evidence;MODE=MSSQLServer;DB_CLOSE_DELAY=-1",
        "spring.autoconfigure.exclude=io.camunda.zeebe.spring.client.CamundaAutoConfiguration",
        "zeebe.client.enabled=false", "camunda.client.zeebe.enabled=false",
        "app.evidence-export.single-bank-enabled=false"
})
@ActiveProfiles("sprint4-http")
class Sprint4EvidenceHttpTests {
    private static volatile boolean exportRoleRevoked;
    private static final int LIMIT = 20 * 1024 * 1024;
    private static final String BASE = "/api/v1/dossiers";
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final Path UPLOADS = Path.of("target", "sprint4-uploads-" + UUID.randomUUID()).toAbsolutePath();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @TestBean(methodName = "testUsers")
    UserDetailsService confirmUserDetailsService;
    @MockitoBean OcrCheckWorker ocrWorker;
    @MockitoBean DocumentScanner scanner;

    @org.junit.jupiter.api.BeforeEach
    void configureTestScanner() {
        org.mockito.Mockito.when(scanner.scan(org.mockito.ArgumentMatchers.any()))
                .thenReturn(DocumentScanner.Verdict.CLEAN);
    }

    @Autowired ServletWebServerApplicationContext server;
    @Autowired JsonMapper json;
    @Autowired EvidenceRetentionService retention;
    @Autowired ApplicationRepository applications;
    @Autowired AuditLogRepository audits;

    static UserDetailsService testUsers() {
        return username -> {
            String role = switch (username) {
                case "reviewer-synthetic", "other-lender", "no-lender" -> "REVIEWER";
                case "restore-synthetic" -> exportRoleRevoked ? "CUSTOMER" : "REVIEWER";
                case "officer-synthetic" -> "OFFICER";
                case "customer-synthetic", "other-customer" -> "CUSTOMER";
                default -> throw new UsernameNotFoundException("Unknown test identity");
            };
            return User.withUsername(username)
                    .password("{noop}" + PASSWORD)
                    .authorities(username.equals("no-lender") ? new String[]{"ROLE_" + role}
                            : new String[]{"ROLE_" + role, username.equals("other-lender") ? "LENDER_OTHER" : "LENDER_DEFAULT"})
                    .build();
        };
    }

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry registry) {
        registry.add("app.storage.location", UPLOADS::toString);
        String sqlUrl = System.getenv("SPRINT4_SQLSERVER_IT_URL");
        if (sqlUrl != null) {
            if (!sqlUrl.matches("jdbc:sqlserver://127\\.0\\.0\\.1:1433;databaseName=RetailLoanSprint4_IT_[a-f0-9]{12};encrypt=true;trustServerCertificate=true")) {
                throw new IllegalArgumentException("Use a dedicated loopback SQL Server database for Sprint 4");
            }
            registry.add("spring.datasource.url", () -> sqlUrl);
            registry.add("spring.datasource.username", () -> System.getenv("SPRINT4_SQLSERVER_IT_USER"));
            registry.add("spring.datasource.password", () -> System.getenv("SPRINT4_SQLSERVER_IT_PASSWORD"));
            registry.add("spring.datasource.driver-class-name", () -> "com.microsoft.sqlserver.jdbc.SQLServerDriver");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"upload", "import-manifest"})
    void bothUploadRoutesAcceptTheExactLimitAndRejectOneMoreByte(String route) throws Exception {
        byte[] bytes = pdf(LIMIT, 1);
        var accepted = upload(route, "LIMIT-" + route, bytes);
        assertThat(accepted.statusCode()).isEqualTo(201);
        var document = json.readTree(accepted.body()).path("documents").path(0);
        assertThat(document.path("fileHashSha256").asString()).isEqualTo(sha256(bytes));

        var rejected = upload(route, "OVER-" + route, pdf(LIMIT + 1, 2));
        assertThat(rejected.statusCode()).isEqualTo(413);
        var problem = json.readTree(rejected.body());
        assertThat(problem.path("code").asString()).isEqualTo("UPLOAD_TOO_LARGE");
        assertThat(problem.path("maxFileSizeBytes").asInt()).isEqualTo(LIMIT);
        assertThat(problem.path("maxRequestSizeBytes").asLong()).isEqualTo(100L * 1024 * 1024);
        assertThat(applications.findById("OVER-" + route)).isEmpty();
    }

    @Test
    void auditKeepsGeneratedExportIdIntactAndStillMasksActor() {
        var row = new com.example.retail_loan_document_completeness_checker.models.AuditLog();
        String id = "1c34281c-e694-48b0-b2d2-730695702c8b";
        row.setDetails("exportId=" + id + ";dossierVersion=1;format=ZIP;actor=079099001234");
        assertThat(row.getDetails()).isEqualTo("exportId=" + id + ";dossierVersion=1;format=ZIP;actor=079****1234");
        row.setDetails("exportId=079099001234;dossierVersion=1");
        assertThat(row.getDetails()).doesNotContain("079099001234");
    }

    @Test
    void zipContainsOnlyTheRequestedVersionAndOfflineVietnameseReport() throws Exception {
        byte[] first = pdf(32, 1);
        byte[] second = pdf(32, 2);
        assertThat(upload("upload", "ARCHIVE-A", first).statusCode()).isEqualTo(201);
        assertThat(upload("upload", "ARCHIVE-A", second).statusCode()).isEqualTo(201);

        var result = download("ARCHIVE-A", "?dossierVersion=1", "reviewer-synthetic");
        assertThat(result.statusCode()).isEqualTo(200);
        assertThat(result.headers().firstValue("Content-Type")).contains("application/zip");
        assertThat(result.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(result.headers().firstValue("Access-Control-Expose-Headers").orElseThrow()).contains("Content-Disposition");
        assertThat(result.headers().firstValue("Content-Disposition").orElseThrow()).contains("Evidence_ARCHIVE-A_v1.zip");
        var bundle = unzip(result.body());
        assertThat(bundle.keySet()).containsExactly("manifest.json", "evidence.json", "evidence.csv", "report.docx");

        var evidence = json.readTree(bundle.get("evidence.json"));
        var manifest = json.readTree(bundle.get("manifest.json"));
        assertThat(manifest.has("retention_class")).isTrue();
        assertThat(manifest.has("deletion_or_hold_state")).isTrue();
        assertThat(manifest.path("export_id").asString()).isEqualTo(evidence.path("exportMetadata").path("exportId").asString());
        assertThat(evidence.path("scope").path("dossierVersion").asInt()).isEqualTo(1);
        assertThat(evidence.path("scope").path("currentVersion").asBoolean()).isFalse();
        assertThat(evidence.path("documents").path(0).path("sha256").asString()).isEqualTo(sha256(first));
        assertThat(evidence.toString()).doesNotContain(sha256(second), "012345678901", "Synthetic Borrower");
        String csv = new String(bundle.get("evidence.csv"), StandardCharsets.UTF_8);
        assertThat(csv).startsWith("\uFEFF").contains(sha256(first)).doesNotContain(sha256(second), "012345678901");

        var docx = unzip(bundle.get("report.docx"));
        assertThat(docx.keySet()).containsExactly("[Content_Types].xml", "_rels/.rels", "word/document.xml");
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        var document = factory.newDocumentBuilder().parse(new ByteArrayInputStream(docx.get("word/document.xml")));
        assertThat(document.getDocumentElement().getTextContent())
                .contains("BIÊN BẢN KIỂM TRA TÍNH ĐẦY ĐỦ HỒ SƠ", "Phiên bản 1", sha256(first))
                .doesNotContain(sha256(second), "012345678901");

        assertThat(audits.findByApplicationApplicationIdOrderByCreatedAtAsc("ARCHIVE-A")).anySatisfy(log -> {
            assertThat(log.getAction()).isEqualTo("DOSSIER_EVIDENCE_EXPORTED");
            assertThat(log.getDetails()).contains("dossierVersion=1", evidence.path("exportMetadata").path("exportId").asString());
        });
        var latest = download("ARCHIVE-A", "", "officer-synthetic");
        assertThat(latest.statusCode()).isEqualTo(200);
        assertThat(json.readTree(unzip(latest.body()).get("evidence.json")).path("scope").path("dossierVersion").asInt())
                .isEqualTo(2);
        var legacy = send(request(BASE + "/ARCHIVE-A/export", "officer-synthetic").GET().build());
        assertThat(legacy.statusCode()).isEqualTo(200);
        assertThat(json.readTree(legacy.body()).path("scope").path("dossierVersion").asInt()).isEqualTo(2);
        Files.write(Path.of("target", "Evidence_ARCHIVE-A_v1.zip"), result.body());
    }

    @Test
    void acceptsTwentyFilesAndRejectsTwentyOneAndMissingManifestFiles() throws Exception {
        var smallPdf = new Upload("sample.pdf", "application/pdf", pdf(32, 1));
        var twenty = upload("upload", "COUNT-20", java.util.Collections.nCopies(20, smallPdf), 20);
        assertThat(twenty.statusCode()).isEqualTo(201);
        assertThat(json.readTree(twenty.body()).path("documents").size()).isEqualTo(20);

        var twentyOne = upload("upload", "COUNT-21", java.util.Collections.nCopies(21, smallPdf), 21);
        assertProblem(twentyOne, 400, "INVALID_DOSSIER_UPLOAD");
        assertThat(applications.findById("COUNT-21")).isEmpty();
        assertProblem(upload("import-manifest", "MANIFEST-MISSING", List.of(smallPdf), 2),
                400, "INCOMPLETE_MANIFEST_BATCH");
        assertThat(applications.findById("MANIFEST-MISSING")).isEmpty();
    }

    @Test
    void rejectsLargeBatchOfIndividuallyAllowedFiles() throws Exception {
        var largePdf = new Upload("sample.pdf", "application/pdf", pdf(19 * 1024 * 1024, 1));
        assertProblem(upload("upload", "BATCH-OVER", java.util.Collections.nCopies(6, largePdf), 6),
                413, "UPLOAD_TOO_LARGE");
        assertThat(applications.findById("BATCH-OVER")).isEmpty();
    }

    @Test
    void invalidSecondFileDoesNotAdvanceVersionOrLeaveStoredFile() throws Exception {
        var good = new Upload("sample.pdf", "application/pdf", pdf(32, 1));
        assertThat(upload("upload", "ATOMIC-UPLOAD", List.of(good), 1).statusCode()).isEqualTo(201);
        long filesBefore = storedFileCount();
        var invalid = new Upload("bad.pdf", "application/pdf", new byte[]{1, 2, 3});
        assertProblem(upload("upload", "ATOMIC-UPLOAD", List.of(good, invalid), 2),
                400, "INVALID_DOSSIER_UPLOAD");
        assertThat(storedFileCount()).isEqualTo(filesBefore);
        var version = send(request(BASE + "/ATOMIC-UPLOAD", "officer-synthetic").GET().build());
        assertThat(json.readTree(version.body()).path("version").asInt()).isEqualTo(1);
    }

    private HttpResponse<byte[]> reopen(String app) throws Exception {
        return send(request(BASE + "/" + app + "/reopen-review", "officer-synthetic")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"affectedSectionConfirmed\":true}")).build());
    }

    @Test
    void resubmissionPreservesStaleUntilTheLatestCompleteBatchIsReviewed() throws Exception {
        String app = "S5-REPEATED";
        var pdf = pdf(1024, 1);
        assertThat(upload("upload", app, pdf).statusCode()).isEqualTo(201);
        var ready = applications.findById(app).orElseThrow();
        ready.setCompletenessStatus(CompletenessStatus.READY_FOR_CREDIT_REVIEW);
        applications.saveAndFlush(ready);
        var mixed = upload("upload-inventory", app, List.of(new Upload("cccd.pdf", "application/pdf", pdf)), 2,
                Map.of("declaredCount", 2, "blocked", List.of(Map.of("position", 2, "reasonCode", "ENCRYPTED"))));
        assertThat(mixed.statusCode()).isEqualTo(201);
        assertProblem(reopen(app), 409, "INCOMPLETE_INTAKE");
        var next = upload("upload", app, List.of(new Upload("contract.pdf", "application/pdf", pdf)), 1);
        assertThat(next.statusCode()).isEqualTo(201);
        var v3 = json.readTree(next.body());
        assertThat(v3.path("version").asInt()).isEqualTo(3);
        assertThat(v3.path("completenessStatus").asString()).isEqualTo("STALE");
        assertThat(v3.path("reopenRequiredConfirmation").asBoolean()).isTrue();
        assertThat(v3.path("affectedDocumentTypes").toString()).contains("NATIONAL_ID", "LABOR_CONTRACT");
        assertProblem(download(app, "", "officer-synthetic"), 409, "EVIDENCE_EXPORT_STALE");
        var outdated = send(request(BASE + "/" + app + "/reopen-review", "officer-synthetic")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"affectedSectionConfirmed\":true,\"expectedVersion\":2}")).build());
        assertProblem(outdated, 409, "STALE_DOSSIER_VERSION");
        assertThat(reopen(app).statusCode()).isEqualTo(200);
        var current = applications.findById(app).orElseThrow();
        assertThat(current.getCompletenessStatus()).isEqualTo(CompletenessStatus.REVIEW_NEEDED);
        assertThat(current.getReopenRequiredConfirmation()).isFalse();
        assertThat(download(app, "", "officer-synthetic").statusCode()).isEqualTo(200);
    }

    @Test
    void scheduledExpiryRunsWithLocksAndOnlyInvalidatesTheCurrentVersion(
            @Autowired DossierExpiryScheduler scheduler, @Autowired DossierExceptionRepository exceptions) throws Exception {
        for (int version : List.of(1, 2)) {
            String app = "S5-EXPIRY-" + version;
            for (int i = 0; i < version; i++) {
                assertThat(upload("upload", app, pdf(1024, 1)).statusCode()).isEqualTo(201);
            }
            var ready = applications.findById(app).orElseThrow();
            ready.setCompletenessStatus(CompletenessStatus.READY_FOR_CREDIT_REVIEW);
            applications.saveAndFlush(ready);

            var waiver = new DossierException();
            waiver.setExceptionId(UUID.randomUUID().toString());
            waiver.setApplicationId(app);
            waiver.setDossierVersion(1);
            waiver.setDocType(DocType.LABOR_CONTRACT);
            waiver.setBasis("Synthetic");
            waiver.setScope("Version 1");
            waiver.setRequestedBy("maker");
            waiver.setApprovedBy("checker");
            waiver.setStatus(DossierException.Status.APPROVED);
            waiver.setCreatedAt(java.time.Instant.now().minusSeconds(120));
            waiver.setExpiresAt(java.time.Instant.now().minusSeconds(60));
            exceptions.saveAndFlush(waiver);

            scheduler.scanAllExpiredExceptions();
            scheduler.scanAllExpiredExceptions();
            assertThat(exceptions.findById(waiver.getExceptionId()).orElseThrow().getStatus())
                    .isEqualTo(DossierException.Status.EXPIRED);
            assertThat(applications.findById(app).orElseThrow().getCompletenessStatus())
                    .isEqualTo(version == 1 ? CompletenessStatus.STALE : CompletenessStatus.READY_FOR_CREDIT_REVIEW);
        }
    }

    @Test
    void pendingFlagAllowsRecoveryOfLegacyIncompleteDossierOnlyOnce() throws Exception {
        String app = "S5-PENDING";
        assertThat(upload("upload", app, pdf(1024, 1)).statusCode()).isEqualTo(201);
        var legacy = applications.findById(app).orElseThrow();
        legacy.setCompletenessStatus(CompletenessStatus.INCOMPLETE);
        legacy.setReopenRequiredConfirmation(true);
        applications.saveAndFlush(legacy);
        assertThat(reopen(app).statusCode()).isEqualTo(200);
        assertProblem(reopen(app), 409, "DOSSIER_NOT_STALE");
    }

    @Test
    void inventoryRetriesCannotCreateAnotherVersionOrRestartAnOldBatch() throws Exception {
        String app = "S5-RETRY";
        var file = new Upload("doc.pdf", "application/pdf", pdf(1024, 1));
        var inventory = Map.of("declaredCount", 1, "blocked", List.of(), "requestId", "a".repeat(32));
        assertThat(upload("upload-inventory", app, List.of(file), 1, inventory).statusCode()).isEqualTo(201);
        assertProblem(upload("upload-inventory", app, List.of(file), 1, inventory), 409, "UPLOAD_ALREADY_RECEIVED");
        var fresh = Map.of("declaredCount", 1, "blocked", List.of(), "requestId", "b".repeat(32));
        var next = upload("upload-inventory", app, List.of(file), 1, fresh);
        assertThat(json.readTree(next.body()).path("version").asInt()).isEqualTo(2);
        assertProblem(upload("upload-inventory", app, List.of(file), 1, inventory), 409, "UPLOAD_ALREADY_RECEIVED");
        assertThat(audits.countByApplicationApplicationIdAndAction(app, "DOSSIER_UPLOADED")).isEqualTo(2);
    }

    @Test
    void listQueriesAreBatchedForTwentyFiveDossiers(@Autowired jakarta.persistence.EntityManagerFactory factory,
                                                     @Autowired DossierController controller) throws Exception {
        byte[] sample = pdf(1024, 1);
        for (int i = 0; i < 25; i++) {
            assertThat(upload("upload", "S5-BATCH-" + i, sample).statusCode()).isEqualTo(201);
        }
        var user = testUsers().loadUserByUsername("officer-synthetic");
        var actor = new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
        var stats = factory.unwrap(org.hibernate.SessionFactory.class).getStatistics();
        boolean enabled = stats.isStatisticsEnabled();
        stats.setStatisticsEnabled(true);
        try {
            long before = stats.getPrepareStatementCount();
            var rows = controller.getAllDossiers("Synthetic", actor, 0, 25);
            long statements = stats.getPrepareStatementCount() - before;
            assertThat(rows).hasSize(25).allSatisfy(row -> assertThat(row.documents()).isNotEmpty());
            // Latest versions, document batch, reasons, confirmations, staff history.
            assertThat(statements).isBetween(1L, 5L);
        } finally {
            stats.setStatisticsEnabled(enabled);
        }
    }

    @Test
    void listPagesKeepLatestVersionsAndRestrictLenderAndOwner() throws Exception {
        String app = "S5-LIST";
        assertThat(upload("upload", app, pdf(1024, 1)).statusCode()).isEqualTo(201);
        assertThat(upload("upload", app, pdf(2048, 2)).statusCode()).isEqualTo(201);
        String path = BASE + "?applicantName=Synthetic&size=1&page=0";
        for (String user : List.of("officer-synthetic", "customer-synthetic")) {
            var result = send(request(path, user).GET().build());
            assertThat(result.statusCode()).isEqualTo(200);
            var rows = json.readTree(result.body());
            assertThat(rows.size()).isEqualTo(1);
            assertThat(rows.path(0).path("applicationId").asString()).isEqualTo(app);
            assertThat(rows.path(0).path("version").asInt()).isEqualTo(2);
        }
        var anotherOwner = send(request(path, "other-customer").GET().build());
        assertThat(anotherOwner.statusCode()).isEqualTo(200);
        assertThat(json.readTree(anotherOwner.body()).size()).isZero();
        var other = send(request(path, "other-lender").GET().build());
        assertThat(other.statusCode()).isEqualTo(200);
        assertThat(json.readTree(other.body()).size()).isZero();
        assertThat(send(request(BASE + "?size=101", "officer-synthetic").GET().build()).statusCode()).isEqualTo(400);
    }

    @Test
    void jsonLimitsHistoryToCurrentVersionAndRecordsMaskedAudit() throws Exception {
        String app = "S5-JSON-HISTORY";
        String path = BASE + "/" + app;
        String staff = "officer-synthetic";
        var v1 = json.readTree(upload("upload", app, pdf(1024, 1)).body());
        String file = v1.path("documents").path(0).path("fileId").asString();
        var review = send(request(path + "/files/" + file + "/review", staff)
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(
                        "{\"decision\":\"ACCEPTED\",\"note\":\"OldVersionNote 000000000000\"}")).build());
        assertThat(review.statusCode()).isEqualTo(200);
        assertThat(audits.findByApplicationApplicationIdOrderByCreatedAtAsc(app)).anySatisfy(log -> {
            assertThat(log.getAction()).isEqualTo("DOCUMENT_REVIEWED");
            assertThat(log.getDetails()).contains("OldVersionNote", "****")
                    .doesNotContain("000000000000", "012345678901");
        });
        assertThat(upload("upload", app, pdf(2048, 2)).statusCode()).isEqualTo(201);
        var exported = send(request(path + "/export", staff).GET().build());
        assertThat(exported.statusCode()).isEqualTo(200);
        var evidence = json.readTree(exported.body());
        assertThat(evidence.path("scope").path("dossierVersion").asInt()).isEqualTo(2);
        assertThat(evidence.toString()).doesNotContain("OldVersionNote");
        assertThat(audits.findByApplicationApplicationIdOrderByCreatedAtAsc(app)).anySatisfy(log -> {
            assertThat(log.getAction()).isEqualTo("DOSSIER_EVIDENCE_EXPORTED");
            assertThat(log.getExportId()).isEqualTo(evidence.path("exportMetadata").path("exportId").asString());
            assertThat(log.getDetails()).contains("dossierVersion=2", "format=JSON");
        });
    }

    @Test
    void staleHandoffKeepsReadOnlyHistoryForAuthorizedStaff() throws Exception {
        String app = "S5-HISTORY";
        String path = BASE + "/" + app;
        String historyPath = path + "/decision-history";
        String staff = "officer-synthetic";
        byte[] original = pdf(1024, 1);
        assertThat(upload("upload", app, original).statusCode()).isEqualTo(201);
        var ready = applications.findById(app).orElseThrow();
        ready.setCompletenessStatus(CompletenessStatus.READY_FOR_CREDIT_REVIEW);
        applications.saveAndFlush(ready);
        var next = upload("upload", app, pdf(2048, 2));
        assertThat(next.statusCode()).isEqualTo(201);
        assertThat(json.readTree(next.body()).path("decisionHistory").size()).isZero();

        var current = json.readTree(send(request(path, staff).GET().build()).body());
        assertThat(current.path("completenessStatus").asString()).isEqualTo("STALE");
        var history = send(request(historyPath, staff).GET().build());
        assertThat(history.statusCode()).isEqualTo(200);
        var rows = json.readTree(history.body());
        assertThat(rows.size()).isEqualTo(2);
        assertThat(current.path("decisionHistory")).isEqualTo(rows);
        for (int index = 0; index < 2; index++) {
            var row = rows.path(index);
            assertThat(row.path("readOnly").asBoolean()).isTrue();
            assertThat(row.path("dossierVersion").asInt()).isEqualTo(2 - index);
            assertThat(row.path("decisionStatus").asString()).isEqualTo(
                    index == 0 ? "STALE" : "READY_FOR_CREDIT_REVIEW");
            assertThat(java.time.Instant.parse(row.path("decidedAt").asString())).isNotNull();
        }
        for (String unauthorized : List.of("other-lender", "customer-synthetic")) {
            assertThat(send(request(historyPath, unauthorized).GET().build()).statusCode()).isEqualTo(403);
            assertThat(download(app, "?dossierVersion=1", unauthorized).statusCode()).isEqualTo(403);
        }
        var customer = send(request(path, "customer-synthetic").GET().build());
        assertThat(customer.statusCode()).isEqualTo(200);
        assertThat(json.readTree(customer.body()).path("decisionHistory").size()).isZero();
        assertProblem(download(app, "", staff), 409, "EVIDENCE_EXPORT_STALE");
        assertProblem(download(app, "?dossierVersion=2", staff), 409, "EVIDENCE_EXPORT_STALE");
        assertProblem(send(request(path + "/export", staff).GET().build()), 409, "EVIDENCE_EXPORT_STALE");
        var archive = download(app, "?dossierVersion=1", staff);
        assertThat(archive.statusCode()).isEqualTo(200);
        var entries = unzip(archive.body());
        var historical = json.readTree(entries.get("evidence.json"));
        assertThat(historical.path("scope").path("currentVersion").asBoolean()).isFalse();
        assertThat(historical.path("documents").path(0).path("sha256").asString()).isEqualTo(sha256(original));
        assertThat(new String(unzip(entries.get("report.docx")).get("word/document.xml"), StandardCharsets.UTF_8))
                .contains("Phiên bản lịch sử");
        assertThat(json.readTree(send(request(historyPath, staff).GET().build()).body())).isEqualTo(rows);
        Files.write(Path.of("target", "Evidence_S5-HISTORY_v1.zip"), archive.body());
        Files.write(Path.of("target", "history-test.json"), history.body());
    }

    @ParameterizedTest
    @ValueSource(strings = {"000042", "000042_001234567890"})
    void preservesPermittedLeadingZerosAndMasksPersonalNumbersInEveryReport(String app) throws Exception {
        String identity = "001234567890";
        String visible = app.equals("000042") ? app : "000042_001****7890";
        var file = new Upload("id_" + identity + ".pdf", "application/pdf", pdf(1024, 3));
        assertThat(upload("upload", app, List.of(file), 1).statusCode()).isEqualTo(201);
        assertThat(applications.findById(app).orElseThrow().getApplicationId()).isEqualTo(app);
        String path = BASE + "/" + app;
        String export = path + "/export";
        var reloaded = json.readTree(send(request(path, "officer-synthetic").GET().build()).body());
        assertThat(reloaded.path("applicationId").asString()).isEqualTo(app);
        assertThat(send(request(export, "customer-synthetic").GET().build()).statusCode()).isEqualTo(403);
        assertThat(send(request(export, "other-lender").GET().build()).statusCode()).isEqualTo(403);
        for (String staff : List.of("officer-synthetic", "reviewer-synthetic")) {
            var legacy = send(request(export, staff).GET().build());
            assertThat(legacy.statusCode()).isEqualTo(200);
            assertThat(legacy.headers().firstValue("Content-Disposition").orElseThrow()).doesNotContain(identity);
            assertThat(new String(legacy.body(), StandardCharsets.UTF_8)).doesNotContain(identity);
            var exposed = json.readTree(legacy.body());
            assertThat(exposed.path("scope").path("applicationId").asString()).isEqualTo(visible);
            assertThat(exposed.path("documents").path(0).path("fileName").asString()).isEqualTo("id_001****7890.pdf");
            var download = download(app, "", staff);
            assertThat(download.statusCode()).isEqualTo(200);
            assertThat(download.headers().firstValue("Content-Disposition").orElseThrow()).doesNotContain(identity);
            var bundle = unzip(download.body());
            var scopeId = json.readTree(bundle.get("evidence.json")).path("scope").path("applicationId");
            assertThat(scopeId.isString()).isTrue();
            assertThat(scopeId.asString()).isEqualTo(visible);
            assertThat(json.readTree(bundle.get("manifest.json")).path("application_id")).isEqualTo(scopeId);
            for (String member : List.of("evidence.json", "manifest.json", "evidence.csv")) {
                assertThat(new String(bundle.get(member), StandardCharsets.UTF_8)).contains(visible).doesNotContain(identity);
            }
            var report = unzip(bundle.get("report.docx")).get("word/document.xml");
            assertThat(new String(report, StandardCharsets.UTF_8)).contains(visible).doesNotContain(identity);
            String label = app.equals("000042") ? "zeros" : "masked";
            Files.write(Path.of("target", "Evidence_" + label + ".zip"), download.body());
            Files.write(Path.of("target", "Evidence_" + label + ".json"), legacy.body());
        }
    }

    @Test
    void exportRequiresVerifiedLenderAndDeniesStaleHandoff() throws Exception {
        String app = "S5-SCOPE";
        assertThat(upload("upload", app, pdf(1024, 1)).statusCode()).isEqualTo(201);
        assertProblem(download(app, "", "no-lender"), 503, "EVIDENCE_EXPORT_SCOPE_UNAVAILABLE");
        assertProblem(send(request(BASE + "/" + app + "/export", "no-lender").GET().build()),
                503, "EVIDENCE_EXPORT_SCOPE_UNAVAILABLE");
        assertProblem(download(app, "", "other-lender"), 403, "FILE_ACCESS_DENIED");
        assertProblem(download(app, "", "customer-synthetic"), 403, "EVIDENCE_EXPORT_ACCESS_DENIED");
        assertThat(download(app, "", "reviewer-synthetic").statusCode()).isEqualTo(200);
        var current = applications.findById(app).orElseThrow();
        current.setCompletenessStatus(CompletenessStatus.STALE);
        applications.saveAndFlush(current);
        assertProblem(download(app, "", "reviewer-synthetic"), 409, "EVIDENCE_EXPORT_STALE");
        assertThat(audits.findByApplicationApplicationIdOrderByCreatedAtAsc(app))
                .filteredOn(a -> a.getAction().equals("DOSSIER_EVIDENCE_EXPORTED")).hasSize(1);
    }

    @Test
    void offlineSampleConnectsReviewToSourcePageAndCorrectVersion(
            @Autowired OcrResultPersistenceService ocr) throws Exception {
        String app = "S5-OFFLINE";
        String staff = "officer-synthetic";
        for (int version = 1; version <= 2; version++) {
            byte[] original = offlinePdf(version);
            var upload = upload("upload", app, List.of(new Upload("source.pdf", "application/pdf", original)), 1);
            assertThat(upload.statusCode()).isEqualTo(201);
            var stored = json.readTree(upload.body()).path("documents").path(0);
            String fileId = stored.path("fileId").asString();
            String outcome = version == 1 ? "MISSING_SIGNATURE" : "VALID";
            var result = new OcrFileResult(fileId, "source.pdf", sha256(original), outcome,
                    null, 2, "Synthetic signature field on page two",
                    List.of(new OcrPageResult(1, "LOAN_APPLICATION", 1.0, List.of(), false, false),
                            new OcrPageResult(2, "LOAN_APPLICATION", 1.0, List.of(), false, true)), null);
            ocr.saveResults(new OcrAnalyzeResponse(app, version, List.of(result)));
            String decision = version == 1 ? "REJECTED" : "ACCEPTED";
            var review = send(request(BASE + "/" + app + "/files/" + fileId + "/review", staff)
                    .header("Content-Type", "application/json")
                    .method("PATCH", HttpRequest.BodyPublishers.ofString(
                            json.writeValueAsString(Map.of("decision", decision)))).build());
            assertThat(review.statusCode()).isEqualTo(200);
            Files.write(Path.of("target", "offline-source-v" + version + ".pdf"), original);
        }
        for (int version = 1; version <= 2; version++) {
            var response = download(app, "?dossierVersion=" + version, staff);
            assertThat(response.statusCode()).isEqualTo(200);
            var entries = unzip(response.body());
            var evidence = json.readTree(entries.get("evidence.json"));
            var doc = evidence.path("documents").path(0);
            var original = Files.readAllBytes(Path.of("target", "offline-source-v" + version + ".pdf"));
            assertThat(doc.path("sha256").asString()).isEqualTo(sha256(original));
            assertThat(doc.path("sourcePage").asInt()).isEqualTo(2);
            String decision = version == 1 ? "REJECTED" : "ACCEPTED";
            assertThat(doc.path("reviewerDecision").asString()).isEqualTo(decision);
            var xml = unzip(entries.get("report.docx")).get("word/document.xml");
            assertThat(new String(xml, StandardCharsets.UTF_8)).contains("Trang nguồn 2 / 2", sha256(original), decision);
            String exportId = evidence.path("exportMetadata").path("exportId").asString();
            assertThat(audits.findByApplicationApplicationIdOrderByCreatedAtAsc(app))
                    .anySatisfy(log -> assertThat(log.getExportId()).isEqualTo(exportId));
            Files.write(Path.of("target", "Evidence_OFFLINE_v" + version + ".zip"), response.body());
        }
    }

    private static byte[] offlinePdf(int version) throws Exception {
        try (var pdf = new org.apache.pdfbox.pdmodel.PDDocument();
             var output = new java.io.ByteArrayOutputStream()) {
            var font = new org.apache.pdfbox.pdmodel.font.PDType1Font(
                    org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA);
            for (int n = 1; n <= 2; n++) {
                var page = new org.apache.pdfbox.pdmodel.PDPage();
                pdf.addPage(page);
                try (var content = new org.apache.pdfbox.pdmodel.PDPageContentStream(pdf, page)) {
                    content.beginText();
                    content.setFont(font, 14);
                    content.newLineAtOffset(48, 710);
                    content.showText("S5-OFFLINE   /   SYNTHETIC TEST   /   v" + version + "   /   Page " + n + " of 2");
                    content.newLineAtOffset(0, -48);
                    content.showText(n == 1 ? "Loan application - see signature field on page 2"
                            : version == 1 ? "Signature field: [empty]" : "Signature field: [synthetic mark present]");
                    content.endText();
                }
            }
            pdf.save(output);
            return output.toByteArray();
        }
    }

    @Test
    void revokedExportRoleCannotReuseEitherDownloadRoute() throws Exception {
        String app = "S5-REVOKED";
        String user = "restore-synthetic";
        assertThat(upload("upload", app, pdf(1024, 1)).statusCode()).isEqualTo(201);
        try {
            var before = download(app, "", user);
            assertThat(before.statusCode()).isEqualTo(200);
            assertThat(before.headers().firstValue("Cache-Control")).contains("no-store");
            exportRoleRevoked = true;
            assertThat(download(app, "?dossierVersion=1", user).statusCode()).isEqualTo(403);
            assertThat(send(request(BASE + "/" + app + "/export", user).GET().build()).statusCode()).isEqualTo(403);
            var logs = audits.findByApplicationApplicationIdOrderByCreatedAtAsc(app);
            assertThat(logs).filteredOn(a -> a.getAction().equals("DOSSIER_EVIDENCE_EXPORTED")).hasSize(1);
            var manifest = json.readTree(unzip(before.body()).get("manifest.json"));
            Files.write(Path.of("target", "revoked-before.json"), json.writeValueAsBytes(Map.of(
                    "sample", "H2", "beforeRevocation", manifest, "zipAfterRevocation", 403,
                    "jsonAfterRevocation", 403, "successfulExports", 1)));
        } finally {
            exportRoleRevoked = false;
        }
    }

    @Test
    void retentionOnlyAffectsTheSelectedVersionAndAuditsOnce() throws Exception {
        String app = "S5-RETENTION";
        assertThat(upload("upload", app, pdf(1024, 1)).statusCode()).isEqualTo(201);
        assertThat(upload("upload", app, pdf(1024, 2)).statusCode()).isEqualTo(201);
        var user = new UsernamePasswordAuthenticationToken(testUsers().loadUserByUsername("reviewer-synthetic"),
                null, testUsers().loadUserByUsername("reviewer-synthetic").getAuthorities());
        var admin = new UsernamePasswordAuthenticationToken("test-lifecycle", null,
                org.springframework.security.core.authority.AuthorityUtils.createAuthorityList(
                        "LENDER_DEFAULT", "EVIDENCE_RETENTION_WRITE"));
        assertThatThrownBy(() -> retention.apply(app, 1, "SYNTHETIC", "HOLD", "TEST-1", user))
                .isInstanceOf(EvidenceExportException.class);
        assertThatThrownBy(() -> retention.apply(app, 1, "SYNTHETIC", "SOFT_DELETED", "TEST-2", admin))
                .isInstanceOf(IllegalStateException.class);
        retention.apply(app, 1, "SYNTHETIC", "HOLD", "TEST-3", admin);
        assertThatThrownBy(() -> retention.apply(app, 1, "SYNTHETIC", "SOFT_DELETED", "TEST-4", admin))
                .isInstanceOf(IllegalStateException.class);
        retention.apply(app, 2, "SYNTHETIC", "ACTIVE", "TEST-5", admin);
        retention.apply(app, 2, "SYNTHETIC", "SOFT_DELETED", "TEST-6", admin);
        retention.apply(app, 2, "SYNTHETIC", "SOFT_DELETED", "TEST-6", admin);
        assertProblem(download(app, "", "reviewer-synthetic"), 409, "EVIDENCE_EXPORT_RESTRICTED");
        assertProblem(send(request(BASE + "/" + app + "/export", "officer-synthetic").GET().build()),
                409, "EVIDENCE_EXPORT_RESTRICTED");
        var historic = download(app, "?dossierVersion=1", "reviewer-synthetic");
        assertThat(historic.statusCode()).isEqualTo(200);
        Files.write(Path.of("target", "Evidence_S5_HOLD.zip"), historic.body());
        var manifest = json.readTree(unzip(historic.body()).get("manifest.json"));
        assertThat(manifest.path("retention_class").asString()).isEqualTo("SYNTHETIC");
        assertThat(manifest.path("deletion_or_hold_state").asString()).isEqualTo("HOLD");
        var logs = audits.findByApplicationApplicationIdOrderByCreatedAtAsc(app);
        assertThat(logs).filteredOn(a -> a.getAction().equals("EVIDENCE_RETENTION_CHANGED")).hasSize(3);
        var currentResponse = send(request(BASE + "/" + app, "officer-synthetic").GET().build());
        assertThat(currentResponse.statusCode()).isEqualTo(200);
        var deleted = json.readTree(currentResponse.body());
        assertThat(deleted.path("version").asInt()).isEqualTo(2);
        var timeline = logs.stream().filter(a -> "EVIDENCE_RETENTION_CHANGED".equals(a.getAction()))
                .map(a -> Map.of("id", a.getAuditLogId(), "at", a.getCreatedAt().toString(),
                        "state", a.getDeletionOrHoldState(), "class", a.getRetentionClass())).toList();
        Files.write(Path.of("target", "retention-before.json"), json.writeValueAsBytes(Map.of(
                "sample", "H2", "heldManifest", manifest, "deletedVersion", 2, "currentExport", 409,
                "deletedDocumentSha256", deleted.path("documents").path(0).path("fileHashSha256").asString(),
                "retentionEvents", timeline)));
        assertThat(logs).filteredOn(a -> a.getAction().equals("DOSSIER_EVIDENCE_EXPORTED")).singleElement().satisfies(a -> {
            assertThat(a.getExportId()).isEqualTo(manifest.path("export_id").asString());
            assertThat(a.getRetentionClass()).isEqualTo("SYNTHETIC");
            assertThat(a.getDeletionOrHoldState()).isEqualTo("HOLD");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"upload", "import-manifest"})
    void mixedBatchReportsPositionWithoutPublishingFiles(String route) throws Exception {
        var good = new Upload("ordinary.pdf", "application/pdf", pdf(1024, 1));
        var wrong = new Upload("private-name.pdf", "application/pdf", TestDocuments.image("png"));
        var result = upload(route, "S5-MIXED-" + route, List.of(good, good, good, good, wrong), 5);
        assertProblem(result, 400, "INVALID_DOSSIER_UPLOAD");
        assertThat(json.readTree(result.body()).path("detail").asString())
                .contains("File 5 of 5", "Batch not saved").doesNotContain("private-name");
        assertThat(applications.findById("S5-MIXED-" + route)).isEmpty();
    }

    @Test
    void persistsClientBlocksWithoutBytesAndKeepsTheOriginalDenominator() throws Exception {
        String app = "S5-CLIENT-BLOCK";
        var good = new Upload("sample.pdf", "application/pdf", TestDocuments.pdf(1));
        var inventory = Map.of("declaredCount", 5, "blocked", List.of(Map.of("position", 3, "reasonCode", "ENCRYPTED")));
        var created = upload("upload-inventory", app, java.util.Collections.nCopies(4, good), 4, inventory);
        assertThat(created.statusCode()).isEqualTo(201);
        var result = json.readTree(created.body());
        var receipt = result.path("inventory");
        assertThat(receipt.path("declaredCount").asInt()).isEqualTo(5);
        assertThat(receipt.path("receivedCount").asInt()).isEqualTo(4);
        assertThat(receipt.path("items").size()).isEqualTo(5);
        var blocked = receipt.path("items").path(2);
        assertThat(blocked.path("source").asString()).isEqualTo("CLIENT");
        assertThat(blocked.path("state").asString()).isEqualTo("BLOCKED");
        assertThat(blocked.path("clientFileId").asString()).isEqualTo("U03");
        assertThat(blocked.path("reasonCode").asString()).isEqualTo("ENCRYPTED");
        assertThat(blocked.path("fileId").isNull()).isTrue();
        assertThat(result.path("documents").size()).isEqualTo(4);
        assertThat(result.path("completenessStatus").asString()).isEqualTo("INCOMPLETE");
        var read = send(request(BASE + "/" + app, "customer-synthetic").GET().build());
        assertThat(read.statusCode()).isEqualTo(200);
        assertThat(json.readTree(read.body()).path("inventory")).isEqualTo(receipt);
        assertProblem(download(app, "", "reviewer-synthetic"), 409, "INCOMPLETE_INTAKE");

        String path = BASE + "/" + app;
        String actor = "reviewer-synthetic";
        String doc = result.path("documents").path(0).path("fileId").asString();
        assertProblem(send(request(path + "/export", actor).GET().build()), 409, "INCOMPLETE_INTAKE");
        assertProblem(send(request(path + "/snapshot?expectedVersion=1", actor)
                .POST(HttpRequest.BodyPublishers.noBody()).build()), 409, "INCOMPLETE_INTAKE");
        assertProblem(send(request(path + "/files/" + doc + "/review", actor)
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"decision\":\"ACCEPTED\"}"))
                .build()), 409, "INCOMPLETE_INTAKE");
        assertProblem(send(request(path + "/confirm", actor).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"reviewerName\":\"test\",\"expectedVersion\":1}"))
                .build()), 409, "INCOMPLETE_INTAKE");

        var retry = upload("upload-inventory", app, List.of(good), 1, Map.of("declaredCount", 1, "blocked", List.of()));
        assertThat(retry.statusCode()).isEqualTo(201);
        assertThat(json.readTree(retry.body()).path("version").asInt()).isEqualTo(2);
        assertProblem(download(app, "?dossierVersion=1", "reviewer-synthetic"), 409, "INCOMPLETE_INTAKE");
        assertThat(download(app, "?dossierVersion=2", "reviewer-synthetic").statusCode()).isEqualTo(200);
    }

    @Test
    void keepsTheReadFailureSeparateFromTheGoodDocument() throws Exception {
        var good = new Upload("a.png", "image/png", TestDocuments.image("png"));
        var damaged = new Upload("b.pdf", "application/pdf", "%PDF-1.7".getBytes(StandardCharsets.US_ASCII));
        var response = upload("upload-inventory", "S5-READ", List.of(good, damaged), 2,
                Map.of("declaredCount", 2, "blocked", List.of()));
        assertThat(response.statusCode()).isEqualTo(201);
        var result = json.readTree(response.body());
        assertThat(result.path("documents").size()).isEqualTo(1);
        var item = result.path("inventory").path("items").path(1);
        assertThat(item.path("state").asString()).isEqualTo("BLOCKED");
        assertThat(item.path("reasonCode").asString()).isEqualTo("DOCUMENT_READ_ERROR");
        assertThat(item.path("fileId").isNull()).isTrue();
    }

    @Test
    void separatesServerRejectionWithoutShiftingFileReferences() throws Exception {
        var first = new Upload("a.jpg", "image/jpeg", TestDocuments.image("jpg"));
        var last = new Upload("b.png", "image/png", TestDocuments.image("png"));
        var wrong = new Upload("private.pdf", "application/pdf", TestDocuments.image("png"));
        var before = storedFileCount();
        var response = upload("upload", "S5-SERVER-BLOCK", List.of(first, wrong, last), 3,
                Map.of("declaredCount", 3, "blocked", List.of()));
        assertThat(response.statusCode()).isEqualTo(201);
        var result = json.readTree(response.body());
        assertThat(storedFileCount()).isEqualTo(before + 2);
        assertThat(result.toString()).doesNotContain("private.pdf");
        var items = result.path("inventory").path("items");
        assertThat(items.path(1).path("state").asString()).isEqualTo("BLOCKED");
        assertThat(items.path(1).path("source").asString()).isEqualTo("SERVER");
        assertThat(items.path(2).path("fileId")).isEqualTo(result.path("documents").path(1).path("fileId"));
    }

    @Test
    void invalidDeclarationsAndAllBlockedFilesDoNotAdvanceTheVersion() throws Exception {
        var good = new Upload("ok.pdf", "application/pdf", TestDocuments.pdf(1));
        var blocked = Map.of("position", 1, "reasonCode", "ENCRYPTED");
        String app = "S5-INVALID";
        var before = storedFileCount();
        assertThat(upload("upload-inventory", app, List.of(good), 1).statusCode()).isEqualTo(400);
        for (var declaration : List.of(
                Map.of("declaredCount", 1, "blocked", List.of(blocked)),
                Map.of("declaredCount", 3, "blocked", List.of(blocked, blocked)),
                Map.of("declaredCount", 2, "blocked", List.of(Map.of("position", 3, "reasonCode", "ENCRYPTED"))),
                Map.of("declaredCount", 2, "blocked", List.of(Map.of("position", 1, "reasonCode", "OTHER"))))) {
            assertProblem(upload("upload", app, List.of(good), 1, declaration), 400, "INVALID_DOSSIER_UPLOAD");
        }
        var wrong = new Upload("bad.pdf", "application/pdf", new byte[]{1});
        assertProblem(upload("upload", app, List.of(wrong), 1, Map.of("declaredCount", 1, "blocked", List.of())),
                400, "INVALID_DOSSIER_UPLOAD");
        assertThat(storedFileCount()).isEqualTo(before);
        assertThat(applications.findById(app)).isEmpty();
    }

    @Test
    void acceptsRealImagesAndPdfInManifestWithExactHashes() throws Exception {
        var files = List.of(new Upload("a.jpg", "image/jpeg", TestDocuments.image("jpg")),
                new Upload("b.png", "image/png", TestDocuments.image("png")),
                new Upload("c.pdf", "application/pdf", TestDocuments.pdf(1)));
        for (String route : List.of("upload", "import-manifest")) {
            verifyIntakeFiles(route, files);
        }
    }

    @Test
    void rejectsFileReferenceFromAnotherDossierEvenForSameOwner() throws Exception {
        var file = new Upload("first.pdf", "application/pdf", TestDocuments.pdf(1));
        var first = upload("upload", "S5-REF-A", List.of(file), 1);
        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(upload("upload", "S5-REF-B", List.of(file), 1).statusCode()).isEqualTo(201);
        String fileId = json.readTree(first.body()).path("documents").path(0).path("fileId").asString();
        var wrong = send(request(BASE + "/S5-REF-B/files/" + fileId + "/content", "customer-synthetic")
                .GET().build());
        assertThat(wrong.statusCode()).isEqualTo(404);
        assertThat(wrong.body()).isNotEqualTo(file.content());
    }

    private void verifyIntakeFiles(String route, List<Upload> files) throws Exception {
        String app = "S5-IMAGES-" + route;
        var result = upload(route, app, files, files.size());
        assertThat(result.statusCode()).isEqualTo(201);
        var docs = json.readTree(result.body()).path("documents");
        for (int i = 0; i < files.size(); i++) {
            var doc = docs.path(i);
            assertThat(doc.path("fileHashSha256").asString()).isEqualTo(sha256(files.get(i).content()));
            assertThat(doc.path("pageCount").asInt()).isEqualTo(1);
            assertThat(doc.path("contentType").asString()).isEqualTo(files.get(i).contentType());
            var content = send(request(BASE + "/" + app + "/files/" + doc.path("fileId").asString()
                    + "/content", route.equals("upload") ? "customer-synthetic" : "officer-synthetic").GET().build());
            assertThat(content.statusCode()).isEqualTo(200);
            assertThat(content.body()).isEqualTo(files.get(i).content());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNAVAILABLE", "REJECTED"})
    void quarantinesWithoutPublishingBytesOrExportingThePartialVersion(String verdict) throws Exception {
        var first = new Upload("good.pdf", "application/pdf", TestDocuments.pdf(1));
        var suspicious = new Upload("private-name.png", "image/png", TestDocuments.image("png"));
        String app = "S5-ISOLATE-" + verdict;
        long before = storedFileCount();
        org.mockito.Mockito.when(scanner.scan(org.mockito.ArgumentMatchers.any()))
                .thenReturn(DocumentScanner.Verdict.CLEAN, DocumentScanner.Verdict.valueOf(verdict));
        var result = upload("upload-inventory", app, List.of(first, suspicious), 2,
                Map.of("declaredCount", 2, "blocked", List.of()));
        assertThat(result.statusCode()).isEqualTo(201);
        assertThat(storedFileCount()).isEqualTo(before + 1);
        var read = send(request(BASE + "/" + app, "customer-synthetic").GET().build());
        var loaded = json.readTree(read.body());
        assertThat(loaded.path("inventory")).isEqualTo(json.readTree(result.body()).path("inventory"));
        var item = loaded.path("inventory").path("items").path(1);
        assertThat(item.path("state").asString()).isEqualTo("QUARANTINED");
        assertThat(item.path("reasonCode").asString()).isEqualTo("SCAN_" + verdict);
        assertThat(item.path("fileId").isNull()).isTrue();
        assertThat(loaded.toString()).doesNotContain(suspicious.name(), sha256(suspicious.content()));
        assertThat(loaded.path("documents").size()).isEqualTo(1);
        assertThat(audits.findByApplicationApplicationIdOrderByCreatedAtAsc(app))
                .anySatisfy(log -> assertThat(log.getDetails()).contains("quarantined=1")
                        .doesNotContain(suspicious.name()));
        String cleanId = loaded.path("documents").path(0).path("fileId").asString();
        assertThat(send(request(BASE + "/" + app + "/files/" + cleanId, "customer-synthetic")
                .GET().build()).body()).isEqualTo(first.content());
        assertThat(send(request(BASE + "/" + app + "/files/U02", "customer-synthetic")
                .GET().build()).statusCode()).isEqualTo(404);
        assertProblem(download(app, "", "reviewer-synthetic"), 409, "INCOMPLETE_INTAKE");
        assertProblem(send(request(BASE + "/" + app + "/export", "reviewer-synthetic")
                .GET().build()), 409, "INCOMPLETE_INTAKE");

        configureTestScanner();
        var retry = upload("upload-inventory", app, List.of(first), 1,
                Map.of("declaredCount", 1, "blocked", List.of()));
        assertThat(retry.statusCode()).isEqualTo(201);
        assertProblem(download(app, "?dossierVersion=1", "reviewer-synthetic"), 409, "INCOMPLETE_INTAKE");
        var zip = download(app, "?dossierVersion=2", "reviewer-synthetic");
        assertThat(zip.statusCode()).isEqualTo(200);
        var entries = unzip(zip.body());
        assertThat(entries.keySet()).containsExactlyInAnyOrder("manifest.json", "evidence.json", "evidence.csv", "report.docx");
        Files.write(Path.of("target", "Evidence_" + app + "_v2.zip"), zip.body());
        assertThat(new String(entries.get("evidence.json"), StandardCharsets.UTF_8))
                .doesNotContain(suspicious.name(), sha256(suspicious.content()));
    }

    @Test
    void unavailableScannerNeverReplacesExistingVersionAndRollsBackManifest() throws Exception {
        var good = new Upload("synthetic.png", "image/png", TestDocuments.image("png"));
        String app = "S5-UNAVAILABLE";
        assertThat(upload("upload", app, List.of(good), 1).statusCode()).isEqualTo(201);
        long before = storedFileCount();
        org.mockito.Mockito.when(scanner.scan(org.mockito.ArgumentMatchers.any()))
                .thenReturn(DocumentScanner.Verdict.UNAVAILABLE);
        var rejected = upload("upload-inventory", app, List.of(good, good), 2,
                Map.of("declaredCount", 2, "blocked", List.of()));
        assertProblem(rejected, 503, "SCAN_UNAVAILABLE");
        var items = json.readTree(rejected.body()).path("items");
        assertThat(items.size()).isEqualTo(2);
        assertThat(items.path(0).path("state").asString()).isEqualTo("QUARANTINED");
        assertProblem(upload("upload", app, List.of(good), 1), 503, "SCAN_UNAVAILABLE");
        org.mockito.Mockito.when(scanner.scan(org.mockito.ArgumentMatchers.any()))
                .thenReturn(DocumentScanner.Verdict.CLEAN, DocumentScanner.Verdict.REJECTED);
        assertProblem(upload("import-manifest", "S5-MANIFEST-SCAN", List.of(good, good), 2), 400, "SCAN_REJECTED");
        assertThat(applications.findById("S5-MANIFEST-SCAN")).isEmpty();
        var current = send(request(BASE + "/" + app, "customer-synthetic").GET().build());
        assertThat(json.readTree(current.body()).path("version").asInt()).isEqualTo(1);
        assertThat(storedFileCount()).isEqualTo(before);
    }

    private static long storedFileCount() throws Exception {
        if (!Files.exists(UPLOADS)) return 0;
        try (var files = Files.list(UPLOADS)) {
            return files.count();
        }
    }

    @Test
    void permissionsAndInvalidVersionsReturnProblemResponses() throws Exception {
        assertProblem(download("NO-SUCH-APP", "", null), 401, "AUTHENTICATION_REQUIRED");
        assertProblem(download("NO-SUCH-APP", "", "customer-synthetic"), 403, "EVIDENCE_EXPORT_ACCESS_DENIED");
        assertProblem(download("NO-SUCH-APP", "?dossierVersion=0", "officer-synthetic"), 400,
                "INVALID_EVIDENCE_EXPORT_REQUEST");
        assertProblem(download("NO-SUCH-APP", "?dossierVersion=1", "officer-synthetic"), 404, "DOSSIER_VERSION_NOT_FOUND");
    }

    @Test
    void csvNeutralizesAnApplicationIdThatStartsWithMinus() throws Exception {
        String applicationId = "-SPRINT4";
        assertThat(upload("upload", applicationId, pdf(32, 1)).statusCode()).isEqualTo(201);
        var result = download(applicationId, "", "reviewer-synthetic");
        assertThat(result.statusCode()).isEqualTo(200);
        var entries = unzip(result.body());
        assertThat(json.readTree(entries.get("evidence.json")).path("scope").path("applicationId").asString())
                .isEqualTo(applicationId);
        assertThat(new String(entries.get("evidence.csv"), StandardCharsets.UTF_8)).contains("\"text: -SPRINT4\"");
        Files.write(Path.of("target", "sprint4-formula-cell.csv"), entries.get("evidence.csv"));
    }

    @Test
    void concurrentFieldDecisionsRequireReloadBeforeRetry() throws Exception {
        String app = "TEST-FIELD-RACE";
        String actor = "officer-synthetic";
        String base = BASE + "/" + app + "/fields";
        var uploaded = upload("upload", app, pdf(1024, 1));
        var file = json.readTree(uploaded.body()).path("documents").path(0).path("fileId").asString();
        var fields = List.of(Map.of("fileId", file, "docType", "NATIONAL_ID", "fieldKey", "tab_probe",
                "rawValue", "LAB", "normalizedValue", "LAB", "pageNumber", 1));
        assertThat(send(request(base + "/ai", actor).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
                        Map.of("dossierVersion", 1, "fields", fields)))).build()).statusCode()).isEqualTo(201);

        var a = fieldEdit(base, "A", 0);
        var b = fieldEdit(base, "B", 0);
        var one = HTTP.sendAsync(a, HttpResponse.BodyHandlers.ofByteArray());
        var two = HTTP.sendAsync(b, HttpResponse.BodyHandlers.ofByteArray());
        var first = one.get(20, java.util.concurrent.TimeUnit.SECONDS);
        var second = two.get(20, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(List.of(first.statusCode(), second.statusCode())).containsExactlyInAnyOrder(200, 409);
        boolean aWon = first.statusCode() == 200;
        assertProblem(aWon ? second : first, 409, "VERSION_CONFLICT");
        assertProblem(send(fieldEdit(base, "LEGACY", null)), 409, "VERSION_CONFLICT");
        var read = send(request(base + "?version=1", actor).GET().build());
        var row = json.readTree(read.body()).path(0);
        assertThat(row.path("verifiedValue").asString()).isEqualTo(aWon ? "A" : "B");
        assertThat(row.path("fieldRevision").asInt()).isEqualTo(1);
        var retry = send(fieldEdit(base, "C", row.path("fieldRevision").asInt()));
        assertThat(retry.statusCode()).isEqualTo(200);
        assertThat(json.readTree(retry.body()).path(0).path("fieldRevision").asInt()).isEqualTo(2);
    }

    private HttpRequest fieldEdit(String base, String value, Integer revision) throws Exception {
        Map<String, Object> edit = new LinkedHashMap<>();
        edit.put("fieldKey", "tab_probe");
        edit.put("verifiedValue", value);
        if (revision != null) edit.put("expectedFieldRevision", revision);
        return request(base + "/verify", "officer-synthetic").header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
                        Map.of("dossierVersion", 1, "fields", List.of(edit))))).build();
    }

    private void assertProblem(HttpResponse<byte[]> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(json.readTree(response.body()).path("code").asString()).isEqualTo(code);
    }

    @Test
    void governanceEvidenceIsScopedToTheLenderAndVersionWithoutFreeText(
            @Autowired com.example.retail_loan_document_completeness_checker.repositories.ExceptionRequestRepository rows)
            throws Exception {
        String app = "LAB-GOVERNANCE";
        assertThat(upload("upload", app, pdf(128, 1)).statusCode()).isEqualTo(201);
        assertThat(upload("upload", app, pdf(128, 2)).statusCode()).isEqualTo(201);
        for (String id : List.of("visible", "other-bank", "old-version", "other-app")) {
            var record = new com.example.retail_loan_document_completeness_checker.models.ExceptionRequest();
            record.setApplicationId(id.equals("other-app") ? "DIFFERENT" : app);
            record.setDossierVersion(id.equals("old-version") ? 1 : 2);
            record.setLenderId(id.equals("other-bank") ? "LENDER_OTHER" : "LENDER_DEFAULT");
            record.setExceptionId(id);
            record.setExceptionType("BANK_STATEMENT");
            record.setStatus("APPROVED");
            record.setMakerUserId("secret-actor");
            record.setMakerRole("OFFICER");
            record.setMakerSubmittedAt(java.time.Instant.now());
            record.setJustification("secret-justification");
            record.setCheckerComment("secret-comment");
            rows.saveAndFlush(record);
        }
        var zip = download(app, "?dossierVersion=2", "reviewer-synthetic");
        assertThat(zip.statusCode()).isEqualTo(200);
        var files = unzip(zip.body());
        var evidence = json.readTree(files.get("evidence.json"));
        assertThat(evidence.path("exceptions").size()).isEqualTo(1);
        assertThat(evidence.at("/exceptions/0/exceptionId").asString()).isEqualTo("visible");
        var report = new String(unzip(files.get("report.docx")).get("word/document.xml"), StandardCharsets.UTF_8);
        for (String text : List.of(report, evidence.toString())) {
            assertThat(text).contains("visible", "APPROVED", "BANK_STATEMENT")
                    .doesNotContain("secret-", "other-bank", "old-version", "other-app");
        }
    }

    @Test
    void exportPreservesPageTwoAndAuditAfterReplacement(@Autowired OcrResultPersistenceService ocr)
            throws Exception {
        String app = "PAGE-SCOPE";
        String actor = "officer-synthetic";
        byte[] source = TestDocuments.pdf(2, 0, 15);
        var uploaded = upload("upload", app, source);
        assertThat(uploaded.statusCode()).isEqualTo(201);
        String file = json.readTree(uploaded.body()).at("/documents/0/fileId").asString();
        String path = BASE + "/" + app + "/files/" + file;
        var first = new OcrPageResult(1, "LABOR_CONTRACT", 0.98, List.of(), false, false);
        var second = new OcrPageResult(2, "UNKNOWN", 0.0, List.of(), false, true);
        for (var pages : List.of(List.of(first), List.of(first, first), List.of(first, second))) {
            var result = new OcrFileResult(file, "sample.pdf", sha256(source), "UNKNOWN", null, 1, null, pages, null);
            var response = new OcrAnalyzeResponse(app, 1, List.of(result));
            if (pages.contains(second)) ocr.saveResults(response);
            else org.assertj.core.api.Assertions.assertThatThrownBy(() -> ocr.saveResults(response))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (int page : List.of(3, 2)) {
            var payload = Map.of("decision", "REJECTED", "reviewerPageAnchor", page, "note", "private-note");
            var edit = send(request(path + "/review", actor).header("Content-Type", "application/json")
                    .method("PATCH", HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload))).build());
            assertThat(edit.statusCode()).isEqualTo(page == 3 ? 400 : 200);
        }
        assertThat(upload("upload", app, pdf(1024, 7)).statusCode()).isEqualTo(201);
        var archive = download(app, "?dossierVersion=1", actor);
        assertThat(archive.statusCode()).isEqualTo(200);
        var files = unzip(archive.body());
        var manifest = json.readTree(files.get("manifest.json"));
        for (String name : List.of("evidence.json", "report.docx", "evidence.csv")) {
            assertThat(manifest.path("sha256").path(name).asString()).isEqualTo(sha256(files.get(name)));
        }
        var evidence = json.readTree(files.get("evidence.json"));
        assertThat(evidence.at("/scope/policyVersion").asString()).isEqualTo("TEST-V1");
        assertThat(evidence.at("/scope/currentVersion").asBoolean()).isFalse();
        var doc = evidence.at("/documents/0");
        assertThat(doc.path("machinePageAnchor").asInt()).isEqualTo(1);
        assertThat(doc.path("reviewerPageAnchor").asInt()).isEqualTo(2);
        assertThat(doc.path("sourcePageLink").asString()).isEqualTo(path + "/content#page=2");
        assertThat(doc.path("reviewerDecision").asString()).isEqualTo("REJECTED");
        String auditId = doc.path("reviewAuditId").asString();
        assertThat(audits.findById(auditId).orElseThrow().getAction()).isEqualTo("DOCUMENT_REVIEWED");
        assertThat(doc.at("/pages/0/requirementId").asString()).isEqualTo("R2");
        assertThat(doc.at("/pages/1/requirementId").isNull()).isTrue();
        assertThat(doc.at("/pages/1/finding").asString()).isEqualTo("UNKNOWN_PAGE");
        assertThat(doc.at("/pages/1/needsReview").asBoolean()).isTrue();
        assertThat(doc.at("/pages/1/sourcePageLink").asString()).isEqualTo(path + "/content#page=2");
        assertThat(send(request(path + "/content", actor).GET().build()).body()).isEqualTo(source);
        assertThat(send(request(path + "/content", "other-lender").GET().build()).statusCode()).isEqualTo(403);
        var report = new String(unzip(files.get("report.docx")).get("word/document.xml"), StandardCharsets.UTF_8);
        assertThat(report).contains("TEST-V1", "REJECTED", auditId, "#page=2").doesNotContain("private-note");
        assertThat(evidence.toString()).doesNotContain("private-note", actor);
    }

    private HttpResponse<byte[]> download(String app, String query, String actor) throws Exception {
        return send(request(BASE + "/" + app + "/export.zip" + query, actor)
                .header("Origin", "http://localhost:5173").GET().build());
    }

    private HttpResponse<byte[]> upload(String route, String app, byte[] pdf) throws Exception {
        return upload(route, app, List.of(new Upload("012345678901.pdf", "application/pdf", pdf)), 1);
    }

    private HttpResponse<byte[]> upload(String route, String app, List<Upload> files, int expectedCount) throws Exception {
        return upload(route, app, files, expectedCount, null);
    }

    private HttpResponse<byte[]> upload(String route, String app, List<Upload> files, int expectedCount,
                                        Object inventory) throws Exception {
        String boundary = "sprint4-" + UUID.randomUUID();
        boolean manifest = route.equals("import-manifest");
        var fields = new LinkedHashMap<String, Object>();
        fields.put("applicationId", app);
        fields.put("productType", "LOAN");
        fields.put("applicantName", "Synthetic Borrower");
        if (inventory != null) fields.put("inventory", inventory);
        if (manifest) {
            fields.put("expectedFileCount", expectedCount);
            fields.put("lenderId", "LENDER_DEFAULT");
            fields.put("policyVersion", "POLICY-TEST");
        }
        String properties = "--" + boundary + "\r\nContent-Disposition: form-data; name=\""
                + (manifest ? "manifest" : "metadata")
                + "\"\r\nContent-Type: application/json\r\n\r\n" + json.writeValueAsString(fields);
        var parts = new java.util.ArrayList<byte[]>();
        parts.add(properties.getBytes(StandardCharsets.UTF_8));
        for (Upload file : files) {
            parts.add(("\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"files\"; filename=\""
                    + file.name() + "\"\r\nContent-Type: " + file.contentType() + "\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            parts.add(file.content());
        }
        parts.add(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
        String actor = manifest ? "officer-synthetic" : "customer-synthetic";
        return send(request(BASE + "/" + route, actor)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArrays(parts)).build());
    }

    private record Upload(String name, String contentType, byte[] content) {}

    private HttpRequest.Builder request(String path, String actor) {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getWebServer().getPort() + path))
                .timeout(Duration.ofSeconds(30));
        if (actor != null) {
            builder.header("Authorization", "Basic " + Base64.getEncoder()
                    .encodeToString((actor + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8)));
        }
        return builder;
    }

    private static HttpResponse<byte[]> send(HttpRequest request) throws Exception {
        return HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private static byte[] pdf(int size, int variant) {
        return TestDocuments.pdf(1, size, variant);
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static Map<String, byte[]> unzip(byte[] bytes) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                entries.put(entry.getName(), zip.readAllBytes());
            }
        }
        return entries;
    }
}

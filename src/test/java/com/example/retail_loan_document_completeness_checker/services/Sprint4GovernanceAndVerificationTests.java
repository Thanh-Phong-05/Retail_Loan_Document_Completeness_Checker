package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.CreateExceptionRequest;
import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.DecideExceptionRequest;
import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeResponse;
import com.example.retail_loan_document_completeness_checker.dto.OcrFileResult;
import com.example.retail_loan_document_completeness_checker.dto.OcrPageResult;
import com.example.retail_loan_document_completeness_checker.dto.UpsertAiFieldsRequest;
import com.example.retail_loan_document_completeness_checker.dto.UploadDossierRequest;
import com.example.retail_loan_document_completeness_checker.dto.VerifyFieldsRequest;
import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ExtractedFieldVerificationRepository;
import com.example.retail_loan_document_completeness_checker.workers.OcrCheckWorker;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "debug=false",
        "spring.autoconfigure.exclude=io.camunda.zeebe.spring.client.CamundaAutoConfiguration",
        "zeebe.client.enabled=false",
        "camunda.client.zeebe.enabled=false",
        "app.camunda.enabled=false",
        "app.storage.location=target/sprint4-test-storage",
        "spring.datasource.url=jdbc:h2:mem:sprint4-governance;MODE=MSSQLServer;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@ActiveProfiles("sprint4-test")
@Transactional
class Sprint4GovernanceAndVerificationTests {

    @MockitoBean
    OcrCheckWorker ocrWorker;

    @Autowired DossierPersistenceService persistenceService;
    @Autowired OcrResultPersistenceService ocrPersistenceService;
    @Autowired FieldVerificationService fieldVerificationService;
    @Autowired DossierSnapshotService snapshotService;
    @Autowired ExceptionReviewService exceptionReviewService;
    @Autowired ApplicationRepository applicationRepository;
    @Autowired ExtractedFieldVerificationRepository fieldRepository;

    private static Authentication auth(String user, String... authorities) {
        var granted = java.util.Arrays.stream(authorities)
                .map(SimpleGrantedAuthority::new)
                .toList();
        return new UsernamePasswordAuthenticationToken(user, "pass", granted);
    }

    private String seedDossierForLender(String lenderAuthority) {
        String appId = "APP-" + UUID.randomUUID().toString().substring(0, 8);
        SecurityContextHolder.getContext().setAuthentication(
                auth("staff-" + lenderAuthority, "ROLE_OFFICER", lenderAuthority)
        );
        try {
            persistenceService.saveUpload(
                    new UploadDossierRequest(appId, "MORTGAGE", "Nguyen Van A"),
                    List.of(new StoredFile(
                            "FILE-" + UUID.randomUUID().toString().substring(0, 8),
                            "cccd.pdf",
                            "stored-cccd.pdf",
                            Path.of("target/cccd.pdf"),
                            "application/pdf",
                            1024L,
                            "a".repeat(64)
                    ))
            );
        } finally {
            SecurityContextHolder.clearContext();
        }
        return appId;
    }

    @Test
    void workerCreatesReviewRowsAndSealRequiresTheReviewerEvenForValidDocuments() {
        String appId = seedDossierForLender("LENDER_VCB");
        var reviewer = auth("staff", "ROLE_REVIEWER", "ROLE_OFFICER", "LENDER_VCB");
        SecurityContextHolder.getContext().setAuthentication(reviewer);
        String fileId;
        try {
            fileId = persistenceService.getLatest(appId).documents().get(0).fileId();
        } finally {
            SecurityContextHolder.clearContext();
        }
        var response = new OcrAnalyzeResponse(appId, 1, List.of(new OcrFileResult(
                fileId, "cccd.pdf", "a".repeat(64), "VALID", null, 1, null,
                List.of(new OcrPageResult(1, "NATIONAL_ID", 0.99, List.of(), false, false)), null,
                List.of(new OcrFileResult.Segment("NATIONAL_ID", 1, 1, List.of(
                        new OcrFileResult.Field("full_name", 1, "Example", "Example", 0.95),
                        new OcrFileResult.Field("date_of_birth", 1, null, null, 0.0)))))));
        ocrPersistenceService.saveResults(response);
        fieldRepository.flush();
        var rows = fieldVerificationService.getFields(appId, 1, reviewer);
        assertThat(rows).hasSize(2).allMatch(row -> row.verificationStatus().equals("UNVERIFIED"));
        assertThatThrownBy(() -> snapshotService.sealSnapshot(appId, 1, reviewer))
                .isInstanceOfSatisfying(ConfirmException.class,
                        e -> assertThat(e.code()).isEqualTo("UNVERIFIED_FIELDS_REMAINING"));
        var decisions = rows.stream().map(row -> new VerifyFieldsRequest.FieldDecision(
                row.fieldKey(), row.rawValue() == null ? "1990-01-01" : row.rawValue(), null)).toList();
        fieldVerificationService.verifyFields(appId, new VerifyFieldsRequest(1, decisions), reviewer);
        ocrPersistenceService.saveResults(response);
        assertThat(fieldVerificationService.isHumanVerificationComplete(appId, 1)).isTrue();
        snapshotService.sealSnapshot(appId, 1, reviewer);
        assertThat(snapshotService.verifySnapshot(appId, 1, reviewer).valid()).isTrue();
    }

    @Test
    void apiAcceptsEighteenOccurrencesAndReturnsAStableKeyForEachSource() {
        String id = "APP-" + UUID.randomUUID().toString().substring(0, 8);
        var reviewer = auth("staff", "ROLE_REVIEWER", "ROLE_OFFICER", "LENDER_VCB");
        SecurityContextHolder.getContext().setAuthentication(reviewer);
        try {
            var files = List.of("first", "second").stream().map(name -> new StoredFile(
                    "FILE-" + UUID.randomUUID().toString().substring(0, 8), name + ".pdf", name + ".pdf",
                    Path.of("target", name + ".pdf"), "application/pdf", 1024L,
                    (name.equals("first") ? "a" : "b").repeat(64))).toList();
            persistenceService.saveUpload(new UploadDossierRequest(id, "MORTGAGE", "Example"), files);
            var docs = persistenceService.getLatest(id).documents();
            var batch = new java.util.ArrayList<UpsertAiFieldsRequest.AiExtractedField>();
            for (var doc : docs) {
                batch.add(new UpsertAiFieldsRequest.AiExtractedField(doc.fileId(), "NATIONAL_ID",
                        "full_name", "Name", "Example", "Example", 1, 0.9));
            }
            for (int i = 0; i < 16; i++) {
                batch.add(new UpsertAiFieldsRequest.AiExtractedField(docs.get(0).fileId(), "NATIONAL_ID",
                        "sample_" + i, "Sample", null, null, 1, 0.0));
            }
            var request = new UpsertAiFieldsRequest(1, batch);
            var rows = fieldVerificationService.saveAiExtractedFields(id, request, reviewer);
            assertThat(rows).hasSize(18);
            assertThat(rows.get(0).fieldKey()).isNotEqualTo(rows.get(1).fieldKey());
            var decision = new VerifyFieldsRequest.FieldDecision(rows.get(0).fieldKey(), "Example", null);
            fieldVerificationService.verifyFields(id, new VerifyFieldsRequest(1, List.of(decision)), reviewer);
            var retry = fieldVerificationService.saveAiExtractedFields(id, request, reviewer);
            assertThat(retry.get(0).verifiedValue()).isEqualTo("Example");
            assertThat(retry.get(1).verifiedValue()).isNull();
            assertThat(fieldVerificationService.getFields(id, 1, reviewer)).hasSize(18);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void multiLenderIsolationBlocksCrossBankAccess() {
        String vcbAppId = seedDossierForLender("LENDER_VCB");

        SecurityContextHolder.getContext().setAuthentication(
                auth("reviewer_bidv", "ROLE_REVIEWER", "ROLE_OFFICER", "LENDER_BIDV")
        );
        try {
            assertThat(persistenceService.getAllLatest())
                    .noneMatch(d -> d.applicationId().equals(vcbAppId));

            assertThatThrownBy(() -> persistenceService.getLatest(vcbAppId))
                    .isInstanceOf(DossierFileAccessException.class);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void aiOcrNeverAutoApprovesAndThreeLayerVerificationWorksWithSnapshotSha256() {
        String appId = seedDossierForLender("LENDER_VCB");
        var vcbReviewer = auth("reviewer_vcb", "ROLE_REVIEWER", "ROLE_OFFICER", "LENDER_VCB");

        SecurityContextHolder.getContext().setAuthentication(vcbReviewer);
        String fileId;
        try {
            fileId = persistenceService.getLatest(appId).documents().get(0).fileId();
        } finally {
            SecurityContextHolder.clearContext();
        }

        // 1. AI trả về kết quả 100% VALID -> hệ thống vẫn khóa ở REVIEW_NEEDED, tuyệt đối không tự duyệt
        ocrPersistenceService.saveResults(new OcrAnalyzeResponse(
                appId,
                1,
                List.of(new OcrFileResult(
                        fileId,
                        "cccd.pdf",
                        "a".repeat(64),
                        "VALID",
                        null,
                        1,
                        null,
                        List.of(new OcrPageResult(1, "NATIONAL_ID", 0.99, List.of("CCCD"), false, false)),
                        null
                ))
        ));

        Application afterAi = applicationRepository.findById(appId).orElseThrow();
        assertThat(afterAi.isAiAutoApproveBlocked()).isTrue();
        assertThat(afterAi.getCompletenessStatus()).isEqualTo(CompletenessStatus.REVIEW_NEEDED);

        // 2. AI đẩy trường dữ liệu bóc tách (lớp 1 & 2) -> lớp 3 bắt buộc null / UNVERIFIED
        SecurityContextHolder.getContext().setAuthentication(vcbReviewer);
        try {
            var aiSaved = fieldVerificationService.saveAiExtractedFields(appId, new UpsertAiFieldsRequest(
                    1,
                    List.of(new UpsertAiFieldsRequest.AiExtractedField(
                            fileId, "NATIONAL_ID", "monthly_income", "Thu nhập tháng",
                            "185.000.000 d", "185000000", 1, 0.94
                    ))
            ));
            assertThat(aiSaved).hasSize(1);
            assertThat(aiSaved.get(0).verifiedValue()).isNull();
            assertThat(aiSaved.get(0).verificationStatus()).isEqualTo("UNVERIFIED");

            // Chưa xác minh xong lớp 3 thì không cho niêm phong Snapshot
            assertThatThrownBy(() -> snapshotService.sealSnapshot(appId, 1, vcbReviewer))
                    .isInstanceOf(ConfirmException.class);

            // 3. Cán bộ người thật sửa lớp 3 thành 18500000 -> trạng thái chuyển thành MODIFIED
            var verified = fieldVerificationService.verifyFields(appId, new VerifyFieldsRequest(
                    1,
                    List.of(new VerifyFieldsRequest.FieldDecision("monthly_income", "18500000", null))
            ), vcbReviewer);
            assertThat(verified.get(0).verifiedValue()).isEqualTo("18500000");
            assertThat(verified.get(0).verificationStatus()).isEqualTo("MODIFIED");

            // 4. Niêm phong Snapshot SHA-256 và kiểm tra toàn vẹn
            var sealed = snapshotService.sealSnapshot(appId, 1, vcbReviewer);
            assertThat(sealed.snapshotSha256()).hasSize(64);
            assertThat(snapshotService.verifySnapshot(appId, 1, vcbReviewer).valid()).isTrue();

            // Giả lập dữ liệu bị chỉnh sửa trái phép sau khi niêm phong -> phát hiện sai lệch SHA-256 ngay
            var fieldEntity = fieldRepository
                    .findByApplicationIdAndDossierVersionAndFieldKey(appId, 1, "monthly_income")
                    .orElseThrow();
            fieldEntity.setVerifiedValue("999999999");
            fieldRepository.saveAndFlush(fieldEntity);

            assertThat(snapshotService.verifySnapshot(appId, 1, vcbReviewer).valid()).isFalse();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void makerCheckerExceptionWorkflowEnforcesFourEyesPrinciple() {
        String appId = seedDossierForLender("LENDER_VCB");
        var maker = auth("maker_vcb", "ROLE_REVIEWER", "ROLE_OFFICER", "LENDER_VCB");
        var sameUserChecker = auth("maker_vcb", "ROLE_CHECKER", "ROLE_OFFICER", "LENDER_VCB");
        var independentChecker = auth("checker_vcb", "ROLE_CHECKER", "ROLE_OFFICER", "LENDER_VCB");

        // Cấp 1 (Maker) gửi yêu cầu ngoại lệ -> camundaVariableSent = reviewAction=ESCALATED
        var created = exceptionReviewService.requestException(
                appId,
                new CreateExceptionRequest(1, "PERIOD_GAP_WAIVER", "Khách hàng nghỉ thai sản tháng 8 có xác nhận công ty"),
                maker
        );
        assertThat(created.status()).isEqualTo("PENDING_APPROVAL");
        assertThat(created.camundaVariableSent()).isEqualTo("reviewAction=ESCALATED");

        // Cấm cùng một người tự phê duyệt yêu cầu ngoại lệ của chính mình
        assertThatThrownBy(() -> exceptionReviewService.decideException(
                appId,
                created.exceptionId(),
                new DecideExceptionRequest("EXCEPTION_APPROVED", "Tự duyệt"),
                sameUserChecker
        )).isInstanceOf(DossierFileAccessException.class);

        // Cấp 2 (Checker độc lập) phê duyệt -> camundaVariableSent = exceptionAction=EXCEPTION_APPROVED
        var approved = exceptionReviewService.decideException(
                appId,
                created.exceptionId(),
                new DecideExceptionRequest("EXCEPTION_APPROVED", "Đã đối chiếu giấy xác nhận nghỉ thai sản hợp lệ"),
                independentChecker
        );
        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(approved.camundaVariableSent()).isEqualTo("exceptionAction=EXCEPTION_APPROVED");

        // Kiểm tra lịch sử quyết định lưu đủ vết
        var history = exceptionReviewService.getDecisionHistory(appId, independentChecker);
        assertThat(history).extracting("decisionType")
                .contains("EXCEPTION_APPROVED", "EXCEPTION_REQUESTED");
    }
}
package com.example.retail_loan_document_completeness_checker;

import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.CreateExceptionRequest;
import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.DecideExceptionRequest;
import com.example.retail_loan_document_completeness_checker.dto.FieldVerificationItemDto;
import com.example.retail_loan_document_completeness_checker.dto.UpsertAiFieldsRequest;
import com.example.retail_loan_document_completeness_checker.dto.VerifyFieldsRequest;
import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.models.ExceptionRequest;
import com.example.retail_loan_document_completeness_checker.models.ExtractedFieldVerification;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DecisionHistoryRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierDecisionHistoryRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierSnapshotRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ExceptionRequestRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ExtractedFieldVerificationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.WorkflowCorrelationRepository;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import com.example.retail_loan_document_completeness_checker.services.DossierProcessStarter;
import com.example.retail_loan_document_completeness_checker.services.DossierStaleService;
import com.example.retail_loan_document_completeness_checker.services.ExceptionReviewService;
import com.example.retail_loan_document_completeness_checker.services.FieldVerificationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class P0CoreSecurityAndWorkflowTest {

    @AfterEach
    void cleanupRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    private Authentication auth(String username, String role, String lenderAuthority) {
        return new UsernamePasswordAuthenticationToken(
                username,
                "pw",
                lenderAuthority == null
                        ? List.of(new SimpleGrantedAuthority(role))
                        : List.of(new SimpleGrantedAuthority(role), new SimpleGrantedAuthority(lenderAuthority))
        );
    }

    private Application app(String id, String lenderId, CompletenessStatus status) {
        Application app = new Application();
        app.setApplicationId(id);
        app.setLenderId(lenderId);
        app.setProductType("MORTGAGE");
        app.setApplicantName("Nguyen Van A");
        app.setCompletenessStatus(status);
        return app;
    }

    @Test
    void lenderResolverKeepsPrefixAndBlocksSpoofedHeader() {
        LenderContextResolver resolver = new LenderContextResolver();
        Authentication vcb = auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB");

        assertEquals("LENDER_VCB", resolver.resolveLenderId(vcb));
        assertTrue(LenderContextResolver.sameLender("LENDER_DEFAULT", "DEFAULT_LENDER"));

        DossierFileAccessException cross = assertThrows(
                DossierFileAccessException.class,
                () -> resolver.requireSameLender(vcb, "LENDER_BIDV")
        );
        assertEquals(HttpStatus.FORBIDDEN, cross.status());
        assertEquals("CROSS_LENDER_ACCESS_DENIED", cross.code());

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader(LenderContextResolver.LENDER_HEADER, "LENDER_BIDV");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));

        DossierFileAccessException headerMismatch = assertThrows(
                DossierFileAccessException.class,
                () -> resolver.resolveLenderId(vcb)
        );
        assertEquals("CROSS_LENDER_HEADER_MISMATCH", headerMismatch.code());

        Authentication noClaim = auth("legacy", "ROLE_REVIEWER", null);
        DossierFileAccessException spoofAttempt = assertThrows(
                DossierFileAccessException.class,
                () -> resolver.resolveLenderId(noClaim)
        );
        assertEquals("CROSS_LENDER_HEADER_MISMATCH", spoofAttempt.code());
    }

    @Test
    void fieldVerificationBlocksAiAutoApproveAndEnforcesHumanModification() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        DossierVersionRepository verRepo = mock(DossierVersionRepository.class);
        ExtractedFieldVerificationRepository fieldRepo = mock(ExtractedFieldVerificationRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);
        FieldVerificationService service = new FieldVerificationService(
                appRepo, verRepo, fieldRepo, auditRepo, new LenderContextResolver()
        );

        Application application = app("APP-1", "LENDER_DEFAULT", CompletenessStatus.REVIEW_NEEDED);
        DossierVersion version = new DossierVersion();
        version.setVersionNumber(1);

        when(appRepo.findByIdForUpdate("APP-1")).thenReturn(Optional.of(application));
        when(verRepo.findByApplicationApplicationIdAndVersionNumber("APP-1", 1)).thenReturn(Optional.of(version));
        when(fieldRepo.save(any(ExtractedFieldVerification.class))).thenAnswer(inv -> inv.getArgument(0));

        UpsertAiFieldsRequest aiReq = new UpsertAiFieldsRequest(1, List.of(
                new UpsertAiFieldsRequest.AiExtractedField(
                        "F-1", "NATIONAL_ID", "id_number", "So CCCD",
                        "079 099 001234", "079099001234", 1, 0.94
                )
        ));
        Authentication reviewer = auth("reviewer", "ROLE_REVIEWER", "LENDER_DEFAULT");
        List<FieldVerificationItemDto> saved = service.saveAiExtractedFields("APP-1", aiReq, reviewer);

        assertEquals(1, saved.size());
        assertNull(saved.get(0).verifiedValue());
        assertEquals("UNVERIFIED", saved.get(0).verificationStatus());

        ExtractedFieldVerification stored = new ExtractedFieldVerification();
        stored.setFieldVerificationId("FV-1");
        stored.setApplicationId("APP-1");
        stored.setDossierVersion(1);
        stored.setLenderId("LENDER_DEFAULT");
        stored.setFieldKey("id_number");
        stored.setRawValue("079 099 001234");
        stored.setNormalizedValue("079099001234");
        stored.setVerificationStatus("UNVERIFIED");

        when(fieldRepo.findByApplicationIdAndDossierVersionAndFieldKey("APP-1", 1, "id_number"))
                .thenReturn(Optional.of(stored));
        when(fieldRepo.findByApplicationIdAndDossierVersionOrderByPageNumberAscFieldKeyAsc("APP-1", 1))
                .thenReturn(List.of(stored));

        assertFalse(service.isHumanVerificationComplete("APP-1", 1));

        Authentication checker = auth("checker", "ROLE_CHECKER", "LENDER_DEFAULT");
        VerifyFieldsRequest verifyReq = new VerifyFieldsRequest(1, List.of(
                new VerifyFieldsRequest.FieldDecision("id_number", "079099001235", "MODIFIED")
        ));
        assertThrows(DossierFileAccessException.class, () -> service.verifyFields("APP-1", verifyReq, checker));

        List<FieldVerificationItemDto> verified = service.verifyFields("APP-1", verifyReq, reviewer);
        assertEquals("079 099 001234", verified.get(0).rawValue());
        assertEquals("079099001235", verified.get(0).verifiedValue());
        assertEquals("MODIFIED", verified.get(0).verificationStatus());
        assertTrue(service.isHumanVerificationComplete("APP-1", 1));
    }

    @Test
    void exceptionReviewBlocksStatutoryNonCheckerSelfApprovalAndExpiry() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        DossierVersionRepository verRepo = mock(DossierVersionRepository.class);
        ExceptionRequestRepository exRepo = mock(ExceptionRequestRepository.class);
        DossierSnapshotRepository snapRepo = mock(DossierSnapshotRepository.class);
        DossierDecisionHistoryRepository histRepo = mock(DossierDecisionHistoryRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);
        WorkflowCorrelationRepository corrRepo = mock(WorkflowCorrelationRepository.class);

        ExceptionReviewService service = new ExceptionReviewService(
                appRepo, verRepo, exRepo, snapRepo, histRepo, auditRepo, corrRepo, null, new LenderContextResolver()
        );

        Authentication reviewer = auth("reviewer", "ROLE_REVIEWER", "LENDER_DEFAULT");
        CreateExceptionRequest statutory = mock(CreateExceptionRequest.class);
        when(statutory.exceptionType()).thenReturn("NATIONAL_ID");
        when(statutory.justification()).thenReturn("Missing ID");

        ConfirmException statutoryEx = assertThrows(
                ConfirmException.class,
                () -> service.requestException("APP-2", statutory, reviewer)
        );
        assertEquals(HttpStatus.BAD_REQUEST, statutoryEx.status());
        assertEquals("STATUTORY_EXCEPTION_FORBIDDEN", statutoryEx.code());

        Application application = app("APP-2", "LENDER_DEFAULT", CompletenessStatus.REVIEW_NEEDED);
        when(appRepo.findByIdForUpdate("APP-2")).thenReturn(Optional.of(application));

        DecideExceptionRequest decideReq = mock(DecideExceptionRequest.class);
        when(decideReq.decision()).thenReturn("APPROVED");
        when(decideReq.comment()).thenReturn("ok");

        DossierFileAccessException wrongRole = assertThrows(
                DossierFileAccessException.class,
                () -> service.decideException("APP-2", "EX-1", decideReq, reviewer)
        );
        assertEquals("CHECKER_ROLE_REQUIRED", wrongRole.code());

        ExceptionRequest pending = new ExceptionRequest();
        pending.setExceptionId("EX-1");
        pending.setApplicationId("APP-2");
        pending.setDossierVersion(1);
        pending.setLenderId("LENDER_DEFAULT");
        pending.setStatus("PENDING_APPROVAL");
        pending.setMakerUserId("checker");
        pending.setExpiresAt(Instant.now().plusSeconds(3600));
        when(exRepo.findByExceptionIdAndApplicationId("EX-1", "APP-2")).thenReturn(Optional.of(pending));

        Authentication checkerSameUser = auth("checker", "ROLE_CHECKER", "LENDER_DEFAULT");
        DossierFileAccessException selfApproval = assertThrows(
                DossierFileAccessException.class,
                () -> service.decideException("APP-2", "EX-1", decideReq, checkerSameUser)
        );
        assertEquals("MAKER_CHECKER_SAME_USER_FORBIDDEN", selfApproval.code());

        pending.setMakerUserId("officer");
        pending.setExpiresAt(Instant.now().minusSeconds(60));
        ConfirmException expired = assertThrows(
                ConfirmException.class,
                () -> service.decideException("APP-2", "EX-1", decideReq, checkerSameUser)
        );
        assertEquals("EXCEPTION_EXPIRED", expired.code());
    }

    @Test
    void stalePolicyTriggerAndCrossLenderDecisionHistoryGuard() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        DossierVersionRepository verRepo = mock(DossierVersionRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);
        DecisionHistoryRepository historyRepo = mock(DecisionHistoryRepository.class);
        DossierProcessStarter starter = mock(DossierProcessStarter.class);

        DossierStaleService service = new DossierStaleService(
                appRepo, verRepo, auditRepo, historyRepo, starter
        );
        Application application = app("APP-3", "LENDER_VCB", CompletenessStatus.READY_FOR_CREDIT_REVIEW);
        DossierVersion version = new DossierVersion();
        version.setVersionNumber(2);

        when(appRepo.findById("APP-3")).thenReturn(Optional.of(application));
        when(appRepo.findByIdForUpdate("APP-3")).thenReturn(Optional.of(application));
        when(verRepo.findFirstByApplicationApplicationIdOrderByVersionNumberDesc("APP-3"))
                .thenReturn(Optional.of(version));
        when(historyRepo.findByApplicationApplicationIdOrderByDecidedAtDesc("APP-3")).thenReturn(List.of());

        Authentication bidv = auth("officer_bidv", "ROLE_OFFICER", "LENDER_BIDV");
        assertThrows(
                DossierFileAccessException.class,
                () -> service.getDecisionHistory("APP-3", null, bidv)
        );

        Authentication vcb = auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB");
        var res = service.triggerPolicyVersionChanged("APP-3", "v2.0", "DMN updated", vcb);
        assertTrue(res.isPresent());
        assertEquals(CompletenessStatus.STALE, application.getCompletenessStatus());
    }
}
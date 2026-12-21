package com.example.retail_loan_document_completeness_checker.security;

import com.example.retail_loan_document_completeness_checker.controllers.ApiExceptionHandler;
import com.example.retail_loan_document_completeness_checker.controllers.DossierController;
import com.example.retail_loan_document_completeness_checker.controllers.DossierExceptionController;
import com.example.retail_loan_document_completeness_checker.controllers.DossierStaleController;
import com.example.retail_loan_document_completeness_checker.controllers.DossierSupplementController;
import com.example.retail_loan_document_completeness_checker.controllers.ManifestImportController;
import com.example.retail_loan_document_completeness_checker.controllers.ManifestImportController.ManifestImportRequest;
import com.example.retail_loan_document_completeness_checker.dto.ConfirmDossierRequest;
import com.example.retail_loan_document_completeness_checker.dto.DossierResponse;
import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.CreateExceptionRequest;
import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.DecideExceptionRequest;
import com.example.retail_loan_document_completeness_checker.dto.MarkStaleRequest;
import com.example.retail_loan_document_completeness_checker.dto.ReopenReviewRequest;
import com.example.retail_loan_document_completeness_checker.dto.RequestSupplementRequest;
import com.example.retail_loan_document_completeness_checker.dto.VerifyFieldsRequest;
import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.exceptions.SupplementRequestException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.example.retail_loan_document_completeness_checker.models.DossierException;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.models.ExceptionRequest;
import com.example.retail_loan_document_completeness_checker.models.ExtractedFieldVerification;
import com.example.retail_loan_document_completeness_checker.models.StaleReasonCode;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DecisionHistoryRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierDecisionHistoryRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierExceptionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierSnapshotRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ExceptionRequestRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ExtractedFieldVerificationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.WorkflowCorrelationRepository;
import com.example.retail_loan_document_completeness_checker.services.ConfirmEligibilityFactsProvider;
import com.example.retail_loan_document_completeness_checker.services.ConfirmReviewFactsSource;
import com.example.retail_loan_document_completeness_checker.services.ConfirmService;
import com.example.retail_loan_document_completeness_checker.services.ConfirmWorkflowGateway;
import com.example.retail_loan_document_completeness_checker.services.DossierProcessStarter;
import com.example.retail_loan_document_completeness_checker.services.DossierService;
import com.example.retail_loan_document_completeness_checker.services.DossierSnapshotService;
import com.example.retail_loan_document_completeness_checker.services.DossierStaleService;
import com.example.retail_loan_document_completeness_checker.services.DossierSupplementService;
import com.example.retail_loan_document_completeness_checker.services.ExceptionReviewService;
import com.example.retail_loan_document_completeness_checker.services.FieldVerificationService;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Sprint5Cat03SecurityAndPiiTests {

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

    private Authentication anonymous() {
        return new AnonymousAuthenticationToken(
                "anon-key",
                "anonymousUser",
                List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))
        );
    }

    @SuppressWarnings("unchecked")
    private <T> ObjectProvider<T> providerOf(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    private Application app(String id, String lenderId, CompletenessStatus status, String ownerSubject) {
        Application application = new Application();
        application.setApplicationId(id);
        application.setLenderId(lenderId);
        application.setProductType("MORTGAGE");
        application.setApplicantName("Nguyen Van A");
        application.setCompletenessStatus(status);
        application.setOwnerSubject(ownerSubject);
        return application;
    }

    private ExceptionReviewService newExceptionReviewService(
            ApplicationRepository appRepo,
            DossierVersionRepository verRepo,
            ExceptionRequestRepository exRepo
    ) {
        return new ExceptionReviewService(
                appRepo,
                verRepo,
                exRepo,
                mock(DossierSnapshotRepository.class),
                mock(DossierDecisionHistoryRepository.class),
                mock(AuditLogRepository.class),
                mock(WorkflowCorrelationRepository.class),
                null,
                new LenderContextResolver()
        );
    }

    // ==================== NHOM A: MAKER-CHECKER & NGOAI LE (01-06) ====================

    @Test
    void cat03_01_governance_selfApproveExceptionBySameMaker_returns403() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        ExceptionRequestRepository exRepo = mock(ExceptionRequestRepository.class);
        ExceptionReviewService service = newExceptionReviewService(appRepo, mock(DossierVersionRepository.class), exRepo);

        Application application = app("APP-01", "LENDER_VCB", CompletenessStatus.REVIEW_NEEDED, null);
        when(appRepo.findByIdForUpdate("APP-01")).thenReturn(Optional.of(application));

        ExceptionRequest pending = new ExceptionRequest();
        pending.setExceptionId("EX-01");
        pending.setApplicationId("APP-01");
        pending.setLenderId("LENDER_VCB");
        pending.setStatus("PENDING_APPROVAL");
        pending.setMakerUserId("checker_vcb");
        pending.setExpiresAt(Instant.now().plusSeconds(3600));
        when(exRepo.findByExceptionIdAndApplicationId("EX-01", "APP-01")).thenReturn(Optional.of(pending));

        DecideExceptionRequest req = mock(DecideExceptionRequest.class);
        when(req.decision()).thenReturn("APPROVED");

        DossierFileAccessException ex = assertThrows(
                DossierFileAccessException.class,
                () -> service.decideException("APP-01", "EX-01", req, auth("checker_vcb", "ROLE_CHECKER", "LENDER_VCB"))
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
        assertEquals("MAKER_CHECKER_SAME_USER_FORBIDDEN", ex.code());
    }

    @Test
    void cat03_02_legacy_selfApproveExceptionBySameRequester_returns403() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        DossierExceptionRepository exRepo = mock(DossierExceptionRepository.class);
        DossierExceptionController controller = new DossierExceptionController(
                appRepo, mock(DossierVersionRepository.class), exRepo, mock(AuditLogRepository.class), new LenderContextResolver()
        );

        when(appRepo.findByIdForUpdate("APP-02"))
                .thenReturn(Optional.of(app("APP-02", "LENDER_VCB", CompletenessStatus.REVIEW_NEEDED, null)));

        DossierException pending = new DossierException();
        pending.setExceptionId("EX-02");
        pending.setApplicationId("APP-02");
        pending.setDocType(DocType.BANK_STATEMENT);
        pending.setRequestedBy("checker_vcb");
        pending.setStatus(DossierException.Status.PENDING);
        pending.setExpiresAt(Instant.now().plusSeconds(3600));
        when(exRepo.findById("EX-02")).thenReturn(Optional.of(pending));

        ResponseEntity<?> res = controller.decide(
                "APP-02",
                "EX-02",
                new DossierExceptionController.DecideExceptionRequest("APPROVED", "tu duyet"),
                auth("checker_vcb", "ROLE_CHECKER", "LENDER_VCB")
        );
        assertEquals(HttpStatus.FORBIDDEN, res.getStatusCode());
        ProblemDetail body = (ProblemDetail) res.getBody();
        assertNotNull(body);
        assertEquals("SELF_APPROVAL_DENIED", body.getProperties().get("code"));
    }

    @Test
    void cat03_03_governance_reviewerCannotApproveException_returns403() {
        ExceptionReviewService service = newExceptionReviewService(
                mock(ApplicationRepository.class), mock(DossierVersionRepository.class), mock(ExceptionRequestRepository.class)
        );
        DecideExceptionRequest req = mock(DecideExceptionRequest.class);
        when(req.decision()).thenReturn("APPROVED");

        DossierFileAccessException ex = assertThrows(
                DossierFileAccessException.class,
                () -> service.decideException("APP-03", "EX-03", req, auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB"))
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
        assertEquals("CHECKER_ROLE_REQUIRED", ex.code());
    }

    @Test
    void cat03_04_governance_checkerCannotCreateException_returns403() {
        ExceptionReviewService service = newExceptionReviewService(
                mock(ApplicationRepository.class), mock(DossierVersionRepository.class), mock(ExceptionRequestRepository.class)
        );
        CreateExceptionRequest req = mock(CreateExceptionRequest.class);
        when(req.exceptionType()).thenReturn("BANK_STATEMENT");
        when(req.justification()).thenReturn("Bo sung sau");

        DossierFileAccessException ex = assertThrows(
                DossierFileAccessException.class,
                () -> service.requestException("APP-04", req, auth("checker_vcb", "ROLE_CHECKER", "LENDER_VCB"))
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
        assertEquals("MAKER_ROLE_REQUIRED", ex.code());
    }

    @Test
    void cat03_05_governance_statutoryNationalIdExceptionBlocked_returns400() {
        ExceptionReviewService service = newExceptionReviewService(
                mock(ApplicationRepository.class), mock(DossierVersionRepository.class), mock(ExceptionRequestRepository.class)
        );
        CreateExceptionRequest req = mock(CreateExceptionRequest.class);
        when(req.exceptionType()).thenReturn("NATIONAL_ID");
        when(req.justification()).thenReturn("Thieu CCCD");

        ConfirmException ex = assertThrows(
                ConfirmException.class,
                () -> service.requestException("APP-05", req, auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB"))
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.status());
        assertEquals("STATUTORY_EXCEPTION_FORBIDDEN", ex.code());
    }

    @Test
    void cat03_06_governance_expiredExceptionCannotBeApproved_returns409() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        ExceptionRequestRepository exRepo = mock(ExceptionRequestRepository.class);
        ExceptionReviewService service = newExceptionReviewService(appRepo, mock(DossierVersionRepository.class), exRepo);

        when(appRepo.findByIdForUpdate("APP-06"))
                .thenReturn(Optional.of(app("APP-06", "LENDER_VCB", CompletenessStatus.REVIEW_NEEDED, null)));

        ExceptionRequest expired = new ExceptionRequest();
        expired.setExceptionId("EX-06");
        expired.setApplicationId("APP-06");
        expired.setLenderId("LENDER_VCB");
        expired.setStatus("PENDING_APPROVAL");
        expired.setMakerUserId("officer_vcb");
        expired.setExpiresAt(Instant.now().minusSeconds(60));
        when(exRepo.findByExceptionIdAndApplicationId("EX-06", "APP-06")).thenReturn(Optional.of(expired));

        DecideExceptionRequest req = mock(DecideExceptionRequest.class);
        when(req.decision()).thenReturn("APPROVED");

        ConfirmException ex = assertThrows(
                ConfirmException.class,
                () -> service.decideException("APP-06", "EX-06", req, auth("checker_vcb", "ROLE_CHECKER", "LENDER_VCB"))
        );
        assertEquals(HttpStatus.CONFLICT, ex.status());
        assertEquals("EXCEPTION_EXPIRED", ex.code());
    }

    // ==================== NHOM B: CHEO LENDER_ID & GIA MAO HEADER (07-12) ====================

    @Test
    void cat03_07_crossLender_fileScopeDeniesDifferentLender() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        when(appRepo.findById("APP-BIDV"))
                .thenReturn(Optional.of(app("APP-BIDV", "LENDER_BIDV", CompletenessStatus.REVIEW_NEEDED, null)));

        PersistedDossierFileScope scope = new PersistedDossierFileScope(appRepo, new LenderContextResolver());
        assertFalse(scope.mayRead(auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB"), "APP-BIDV"));
    }

    @Test
    void cat03_08_crossLender_spoofedHeaderDenied_returns403() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(LenderContextResolver.LENDER_HEADER, "LENDER_BIDV");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        LenderContextResolver resolver = new LenderContextResolver();
        DossierFileAccessException ex = assertThrows(
                DossierFileAccessException.class,
                () -> resolver.resolveLenderId(auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB"))
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
        assertEquals("CROSS_LENDER_HEADER_MISMATCH", ex.code());
    }

    @Test
    void cat03_09_crossLender_exceptionDecisionDenied_returns403() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        when(appRepo.findByIdForUpdate("APP-BIDV"))
                .thenReturn(Optional.of(app("APP-BIDV", "LENDER_BIDV", CompletenessStatus.REVIEW_NEEDED, null)));

        ExceptionReviewService service = newExceptionReviewService(
                appRepo, mock(DossierVersionRepository.class), mock(ExceptionRequestRepository.class)
        );
        DecideExceptionRequest req = mock(DecideExceptionRequest.class);
        when(req.decision()).thenReturn("APPROVED");

        DossierFileAccessException ex = assertThrows(
                DossierFileAccessException.class,
                () -> service.decideException("APP-BIDV", "EX-1", req, auth("checker_vcb", "ROLE_CHECKER", "LENDER_VCB"))
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
        assertEquals("CROSS_LENDER_ACCESS_DENIED", ex.code());
    }

    @Test
    void cat03_10_crossLender_fieldVerifyDenied_returns403() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        when(appRepo.findByIdForUpdate("APP-BIDV"))
                .thenReturn(Optional.of(app("APP-BIDV", "LENDER_BIDV", CompletenessStatus.REVIEW_NEEDED, null)));

        FieldVerificationService service = new FieldVerificationService(
                appRepo,
                mock(DossierVersionRepository.class),
                mock(ExtractedFieldVerificationRepository.class),
                mock(AuditLogRepository.class),
                new LenderContextResolver()
        );
        VerifyFieldsRequest req = new VerifyFieldsRequest(1, List.of(
                new VerifyFieldsRequest.FieldDecision("id_number", "079099001234", "VERIFIED")
        ));

        DossierFileAccessException ex = assertThrows(
                DossierFileAccessException.class,
                () -> service.verifyFields("APP-BIDV", req, auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB"))
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
        assertEquals("CROSS_LENDER_ACCESS_DENIED", ex.code());
    }

    @Test
    void cat03_11_crossLender_staleDecisionHistoryAndSupplementDenied_returns403() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        when(appRepo.findById("APP-VCB"))
                .thenReturn(Optional.of(app("APP-VCB", "LENDER_VCB", CompletenessStatus.REVIEW_NEEDED, null)));
        when(appRepo.findByIdForUpdate("APP-VCB"))
                .thenReturn(Optional.of(app("APP-VCB", "LENDER_VCB", CompletenessStatus.REVIEW_NEEDED, null)));

        DossierStaleService staleService = new DossierStaleService(
                appRepo, mock(DossierVersionRepository.class), mock(AuditLogRepository.class),
                mock(DecisionHistoryRepository.class), mock(DossierProcessStarter.class)
        );
        DossierSupplementService supplementService = new DossierSupplementService(
                appRepo, mock(AuditLogRepository.class)
        );

        Authentication bidv = auth("officer_bidv", "ROLE_OFFICER", "LENDER_BIDV");
        assertEquals("CROSS_LENDER_ACCESS_DENIED", assertThrows(
                DossierFileAccessException.class,
                () -> staleService.getDecisionHistory("APP-VCB", null, bidv)
        ).code());

        RequestSupplementRequest supReq = mock(RequestSupplementRequest.class);
        when(supReq.reason()).thenReturn("Thieu sao ke");
        assertEquals("CROSS_LENDER_ACCESS_DENIED", assertThrows(
                DossierFileAccessException.class,
                () -> supplementService.requestSupplement("APP-VCB", supReq, bidv)
        ).code());
    }

    @Test
    void cat03_12_crossLender_localConfirmCaseScopeDeniesDifferentLender() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        when(appRepo.findById("APP-BIDV"))
                .thenReturn(Optional.of(app("APP-BIDV", "LENDER_BIDV", CompletenessStatus.REVIEW_NEEDED, null)));

        LocalConfirmCaseScope scope = new LocalConfirmCaseScope(
                providerOf(appRepo), providerOf(new LenderContextResolver())
        );
        assertFalse(scope.mayConfirm(auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB"), "APP-BIDV"));
        assertTrue(scope.mayConfirm(auth("officer_bidv", "ROLE_OFFICER", "LENDER_BIDV"), "APP-BIDV"));
    }

    // ==================== NHOM C: DOI NGUOI XU LY & CO LAP OWNER (13-16) ====================

    @Test
    void cat03_13_customerCannotReadOtherCustomersDossier() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        when(appRepo.findById("APP-CUST-B"))
                .thenReturn(Optional.of(app("APP-CUST-B", "LENDER_DEFAULT", CompletenessStatus.REVIEW_NEEDED, "079099009999")));

        PersistedDossierFileScope scope = new PersistedDossierFileScope(appRepo, new LenderContextResolver());
        assertFalse(scope.mayRead(auth("079099001234", "ROLE_CUSTOMER", "LENDER_DEFAULT"), "APP-CUST-B"));
    }

    @Test
    void cat03_14_customerCannotListOtherCustomersDossiers() {
        DossierService dossierService = mock(DossierService.class);
        ApplicationRepository appRepo = mock(ApplicationRepository.class);

        DossierResponse own = mock(DossierResponse.class);
        when(own.applicationId()).thenReturn("APP-CUST-A");
        DossierResponse other = mock(DossierResponse.class);
        when(other.applicationId()).thenReturn("APP-CUST-B");

        when(dossierService.getAllDossiers()).thenReturn(List.of(own, other));
        when(appRepo.findById("APP-CUST-A"))
                .thenReturn(Optional.of(app("APP-CUST-A", "LENDER_DEFAULT", CompletenessStatus.REVIEW_NEEDED, "079099001234")));
        when(appRepo.findById("APP-CUST-B"))
                .thenReturn(Optional.of(app("APP-CUST-B", "LENDER_DEFAULT", CompletenessStatus.REVIEW_NEEDED, "079099009999")));

        DossierController controller = new DossierController(
                dossierService,
                mock(Validator.class),
                providerOf(null),
                providerOf(null),
                mock(DossierFileAuthorizationService.class),
                providerOf(null),
                providerOf(appRepo),
                providerOf(new LenderContextResolver())
        );

        List<DossierResponse> result = controller.getAllDossiers(
                null, auth("079099001234", "ROLE_CUSTOMER", "LENDER_DEFAULT")
        );
        assertEquals(1, result.size());
        assertEquals("APP-CUST-A", result.get(0).applicationId());
    }

    @Test
    void cat03_15_customerCannotEnumerateMissingDossierIds() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        when(appRepo.findById("APP-UNKNOWN")).thenReturn(Optional.empty());

        PersistedDossierFileScope scope = new PersistedDossierFileScope(appRepo, new LenderContextResolver());
        assertFalse(scope.mayRead(auth("079099001234", "ROLE_CUSTOMER", "LENDER_DEFAULT"), "APP-UNKNOWN"));
    }

    @Test
    void cat03_16_anonymousReadReturns401AndCheckerCannotConfirmForReviewer() {
        DossierFileAuthorizationService fileAuth = new DossierFileAuthorizationService(providerOf(null));
        DossierFileAccessException anonEx = assertThrows(
                DossierFileAccessException.class,
                () -> fileAuth.requireRead(anonymous(), "APP-16")
        );
        assertEquals(HttpStatus.UNAUTHORIZED, anonEx.status());

        ConfirmAuthorizationService confirmAuth = new ConfirmAuthorizationService(providerOf((a, id) -> true));
        assertEquals(
                ConfirmAuthorizationService.Outcome.ROLE_DENIED,
                confirmAuth.evaluate(auth("checker_vcb", "ROLE_CHECKER", "LENDER_VCB"), "APP-16")
        );
    }

    // ==================== NHOM D: HO SO STALE & DOI QUY DINH (17-21) ====================

    @Test
    void cat03_17_stale_confirmBlocked_returns409() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        DossierVersionRepository verRepo = mock(DossierVersionRepository.class);
        ConfirmAuthorizationService confirmAuth = new ConfirmAuthorizationService(providerOf((a, id) -> true));

        Application staleApp = app("APP-17", "LENDER_VCB", CompletenessStatus.STALE, null);
        DossierVersion version = new DossierVersion();
        version.setVersionNumber(0);
        when(appRepo.findByIdForUpdate("APP-17")).thenReturn(Optional.of(staleApp));
        when(verRepo.findFirstByApplicationApplicationIdOrderByVersionNumberDesc("APP-17"))
                .thenReturn(Optional.of(version));

        ConfirmService service = new ConfirmService(
                confirmAuth, appRepo, verRepo, mock(AuditLogRepository.class),
                mock(ConfirmEligibilityFactsProvider.class),
                providerOf(mock(ConfirmReviewFactsSource.class)),
                providerOf(mock(ConfirmWorkflowGateway.class))
        );

        ConfirmException ex = assertThrows(
                ConfirmException.class,
                () -> service.confirm("APP-17", mock(ConfirmDossierRequest.class), auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB"))
        );
        assertEquals(HttpStatus.CONFLICT, ex.status());
        assertEquals("DOSSIER_STALE_RECONFIRM_REQUIRED", ex.code());
    }

    @Test
    void cat03_18_stale_sealSnapshotBlocked_returns409() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        when(appRepo.findByIdForUpdate("APP-18"))
                .thenReturn(Optional.of(app("APP-18", "LENDER_VCB", CompletenessStatus.STALE, null)));

        DossierSnapshotService snapshotService = new DossierSnapshotService(
                appRepo,
                mock(DossierVersionRepository.class),
                mock(ExtractedFieldVerificationRepository.class),
                mock(DossierSnapshotRepository.class),
                mock(DossierDecisionHistoryRepository.class),
                mock(AuditLogRepository.class),
                mock(FieldVerificationService.class),
                new LenderContextResolver()
        );

        ConfirmException ex = assertThrows(
                ConfirmException.class,
                () -> snapshotService.sealSnapshot("APP-18", 1, 1, auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB"))
        );
        assertEquals(HttpStatus.CONFLICT, ex.status());
        assertEquals("DOSSIER_STALE_RECONFIRM_REQUIRED", ex.code());
    }

    @Test
    void cat03_19_stale_requestSupplementBlocked_returns409() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        when(appRepo.findByIdForUpdate("APP-19"))
                .thenReturn(Optional.of(app("APP-19", "LENDER_VCB", CompletenessStatus.STALE, null)));

        DossierSupplementService service = new DossierSupplementService(appRepo, mock(AuditLogRepository.class));
        RequestSupplementRequest req = mock(RequestSupplementRequest.class);
        when(req.reason()).thenReturn("Can bo sung sao ke");

        SupplementRequestException ex = assertThrows(
                SupplementRequestException.class,
                () -> service.requestSupplement("APP-19", req, auth("officer_vcb", "ROLE_OFFICER", "LENDER_VCB"))
        );
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        assertEquals("DOSSIER_STALE_REOPEN_REQUIRED", ex.getCode());
    }

    @Test
    void cat03_20_stale_reopenWithoutConfirmationBlocked_returns400() {
        DossierStaleService service = new DossierStaleService(
                mock(ApplicationRepository.class), mock(DossierVersionRepository.class),
                mock(AuditLogRepository.class), mock(DecisionHistoryRepository.class), mock(DossierProcessStarter.class)
        );
        ReopenReviewRequest req = mock(ReopenReviewRequest.class);
        when(req.affectedSectionConfirmed()).thenReturn(false);

        ConfirmException ex = assertThrows(
                ConfirmException.class,
                () -> service.reopenReview("APP-20", req, auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB"))
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.status());
        assertEquals("AFFECTED_SECTION_CONFIRMATION_REQUIRED", ex.code());
    }

    @Test
    void cat03_21_stale_checkerCannotTriggerExpiredCheckAndPolicyChangeMarksStale() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        DossierVersionRepository verRepo = mock(DossierVersionRepository.class);
        Application readyApp = app("APP-21", "LENDER_VCB", CompletenessStatus.READY_FOR_CREDIT_REVIEW, null);
        DossierVersion ver = new DossierVersion();
        ver.setVersionNumber(2);

        when(appRepo.findById("APP-21")).thenReturn(Optional.of(readyApp));
        when(appRepo.findByIdForUpdate("APP-21")).thenReturn(Optional.of(readyApp));
        when(verRepo.findFirstByApplicationApplicationIdOrderByVersionNumberDesc("APP-21"))
                .thenReturn(Optional.of(ver));

        DossierStaleService staleService = new DossierStaleService(
                appRepo, verRepo, mock(AuditLogRepository.class),
                mock(DecisionHistoryRepository.class), mock(DossierProcessStarter.class)
        );
        DossierStaleController controller = new DossierStaleController(staleService);

        DossierFileAccessException checkerEx = assertThrows(
                DossierFileAccessException.class,
                () -> controller.checkExpired("APP-21", auth("checker_vcb", "ROLE_CHECKER", "LENDER_VCB"))
        );
        assertEquals(HttpStatus.FORBIDDEN, checkerEx.status());

        var staleRes = staleService.triggerPolicyVersionChanged(
                "APP-21", "v2.0", "Cap nhat quy dinh DMN", auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB")
        );
        assertTrue(staleRes.isPresent());
        assertEquals(CompletenessStatus.STALE, readyApp.getCompletenessStatus());
        assertEquals(StaleReasonCode.POLICY_VERSION_CHANGED, readyApp.getStaleReasonCode());
    }

    // ==================== NHOM E: CHONG ADMIN BYPASS (22-26) ====================

    @Test
    void cat03_22_adminBypass_cannotReadDossierOrFiles_returns403() {
        DossierFileAuthorizationService fileAuth = new DossierFileAuthorizationService(providerOf((a, id) -> true));
        DossierFileAccessException ex = assertThrows(
                DossierFileAccessException.class,
                () -> fileAuth.requireRead(auth("admin", "ROLE_ADMIN", "LENDER_DEFAULT"), "APP-22")
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
        assertEquals("FILE_ACCESS_DENIED", ex.code());
    }

    @Test
    void cat03_23_adminBypass_cannotConfirmDossier_returns403() {
        ConfirmAuthorizationService confirmAuth = new ConfirmAuthorizationService(providerOf((a, id) -> true));
        ConfirmException ex = assertThrows(
                ConfirmException.class,
                () -> confirmAuth.requireAccess(auth("admin", "ROLE_ADMIN", "LENDER_DEFAULT"), "APP-23")
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
        assertEquals("CONFIRM_ACCESS_DENIED", ex.code());
    }

    @Test
    void cat03_24_adminBypass_cannotCreateOrApproveException_returns403() {
        ExceptionReviewService service = newExceptionReviewService(
                mock(ApplicationRepository.class), mock(DossierVersionRepository.class), mock(ExceptionRequestRepository.class)
        );
        Authentication admin = auth("admin", "ROLE_ADMIN", "LENDER_DEFAULT");

        assertEquals("MAKER_ROLE_REQUIRED", assertThrows(
                DossierFileAccessException.class,
                () -> service.requestException("APP-24", mock(CreateExceptionRequest.class), admin)
        ).code());

        assertEquals("CHECKER_ROLE_REQUIRED", assertThrows(
                DossierFileAccessException.class,
                () -> service.decideException("APP-24", "EX-24", mock(DecideExceptionRequest.class), admin)
        ).code());
    }

    @Test
    void cat03_25_adminBypass_cannotVerifyFieldsOrSealSnapshot_returns403() {
        Authentication admin = auth("admin", "ROLE_ADMIN", "LENDER_DEFAULT");
        FieldVerificationService fieldService = new FieldVerificationService(
                mock(ApplicationRepository.class), mock(DossierVersionRepository.class),
                mock(ExtractedFieldVerificationRepository.class), mock(AuditLogRepository.class),
                new LenderContextResolver()
        );
        DossierSnapshotService snapshotService = new DossierSnapshotService(
                mock(ApplicationRepository.class), mock(DossierVersionRepository.class),
                mock(ExtractedFieldVerificationRepository.class), mock(DossierSnapshotRepository.class),
                mock(DossierDecisionHistoryRepository.class), mock(AuditLogRepository.class),
                fieldService, new LenderContextResolver()
        );

        assertEquals("REVIEWER_ROLE_REQUIRED", assertThrows(
                DossierFileAccessException.class,
                () -> fieldService.verifyFields("APP-25", mock(VerifyFieldsRequest.class), admin)
        ).code());

        assertEquals("STAFF_ROLE_REQUIRED", assertThrows(
                DossierFileAccessException.class,
                () -> snapshotService.sealSnapshot("APP-25", 1, 1, admin)
        ).code());
    }

    @Test
    void cat03_26_adminBypass_cannotInvalidateReopenSupplementOrExport_returns403() {
        Authentication admin = auth("admin", "ROLE_ADMIN", "LENDER_DEFAULT");
        DossierStaleController staleController = new DossierStaleController(mock(DossierStaleService.class));
        DossierSupplementController supController = new DossierSupplementController(mock(DossierSupplementService.class));
        DossierController dossierController = new DossierController(
                mock(DossierService.class), mock(Validator.class),
                providerOf(null), providerOf(null),
                new DossierFileAuthorizationService(providerOf((a, id) -> true))
        );

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(
                DossierFileAccessException.class,
                () -> staleController.invalidate("APP-26", mock(MarkStaleRequest.class), admin)
        ).status());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(
                DossierFileAccessException.class,
                () -> staleController.reopenReview("APP-26", mock(ReopenReviewRequest.class), admin)
        ).status());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(
                DossierFileAccessException.class,
                () -> supController.requestSupplement("APP-26", mock(RequestSupplementRequest.class), admin)
        ).status());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(
                DossierFileAccessException.class,
                () -> dossierController.exportEvidencePackage("APP-26", admin)
        ).status());
    }

    // ==================== NHOM F: PII MASKING & AUDIT LOGS (27-30) ====================

    @Test
    void cat03_27_pii_maskIdentifierCoversCccdCmndAndBankAccounts() {
        assertEquals("0790****1234", PiiMaskingUtil.maskIdentifier("079099001234"));
        assertEquals("0790****1234", PiiMaskingUtil.maskIdentifier("079 099 001234"));
        assertEquals("025****456", PiiMaskingUtil.maskIdentifier("025123456"));
        assertEquals("1903****2345", PiiMaskingUtil.maskIdentifier("1903456789012345"));
        assertEquals("reviewer_vcb", PiiMaskingUtil.maskIdentifier("reviewer_vcb"));
    }

    @Test
    void cat03_28_pii_maskTextRedactsSpacedCccdBankPasswordTokenAndSalary() {
        String raw = "CCCD=079 099 001234; TK=1903-4567-8901-2345; password=MySecret123; "
                + "Authorization: Bearer abcdef.ghijk.lmnop; lương: 25.000.000 VND; thu nhập=18000000";
        String masked = PiiMaskingUtil.maskText(raw);

        assertFalse(masked.contains("079 099 001234"));
        assertFalse(masked.contains("1903-4567-8901-2345"));
        assertFalse(masked.contains("MySecret123"));
        assertFalse(masked.contains("abcdef.ghijk.lmnop"));
        assertFalse(masked.contains("25.000.000"));
        assertFalse(masked.contains("18000000"));
        assertTrue(masked.contains("[REDACTED]"));
    }

    @Test
    void cat03_29_pii_manifestImportAuditLogMasksCccdUsername() {
        DossierService dossierService = mock(DossierService.class);
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);

        DossierResponse response = mock(DossierResponse.class);
        when(response.applicationId()).thenReturn("APP-PII-29");
        when(dossierService.upload(any(), any())).thenReturn(response);
        when(appRepo.findById("APP-PII-29"))
                .thenReturn(Optional.of(app("APP-PII-29", "LENDER_DEFAULT", CompletenessStatus.REVIEW_NEEDED, "079099001234")));

        ManifestImportController controller = new ManifestImportController(
                dossierService, appRepo, auditRepo, new LenderContextResolver()
        );
        ManifestImportRequest manifest = new ManifestImportRequest(
                "LENDER_DEFAULT", "APP-PII-29", "MORTGAGE", "Nguyen Van A", "v1.0", "2026-12-27T08:00:00Z", 1
        );
        MockMultipartFile file = new MockMultipartFile("files", "cccd.pdf", "application/pdf", new byte[]{1, 2, 3});

        ResponseEntity<?> res = controller.importManifest(
                manifest, List.of(file), auth("079099001234", "ROLE_OFFICER", "LENDER_DEFAULT")
        );
        assertEquals(HttpStatus.CREATED, res.getStatusCode());

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditRepo).save(captor.capture());
        String details = captor.getValue().getDetails();
        assertFalse(details.contains("079099001234"));
        assertTrue(details.contains("0790****1234"));
    }

    @Test
    void cat03_30_pii_apiExceptionHandlerMasksSensitiveErrorDetail() {
        ApiExceptionHandler handler = new ApiExceptionHandler();
        IllegalArgumentException rawError = new IllegalArgumentException(
                "Loi khach hang CCCD 079099001234, luong: 30.000.000 VND, password=SecretValue!"
        );

        ProblemDetail pd = ReflectionTestUtils.invokeMethod(handler, "illegalArgument", rawError);
        assertNotNull(pd);
        String detail = pd.getDetail();
        assertNotNull(detail);
        assertFalse(detail.contains("079099001234"));
        assertFalse(detail.contains("30.000.000"));
        assertFalse(detail.contains("SecretValue!"));
    }
}
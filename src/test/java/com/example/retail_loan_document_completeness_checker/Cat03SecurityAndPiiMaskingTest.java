package com.example.retail_loan_document_completeness_checker;

import com.example.retail_loan_document_completeness_checker.controllers.ApiExceptionHandler;
import com.example.retail_loan_document_completeness_checker.controllers.AuthRegistrationController;
import com.example.retail_loan_document_completeness_checker.controllers.AuthRegistrationController.RegisterCustomerRequest;
import com.example.retail_loan_document_completeness_checker.controllers.DossierController;
import com.example.retail_loan_document_completeness_checker.controllers.DossierExceptionController;
import com.example.retail_loan_document_completeness_checker.controllers.DossierExceptionController.CreateExceptionRequest;
import com.example.retail_loan_document_completeness_checker.controllers.DossierExceptionController.DecideExceptionRequest;
import com.example.retail_loan_document_completeness_checker.controllers.DossierStaleController;
import com.example.retail_loan_document_completeness_checker.controllers.DossierSupplementController;
import com.example.retail_loan_document_completeness_checker.controllers.DossierSupplementExceptionHandler;
import com.example.retail_loan_document_completeness_checker.controllers.ManifestImportController;
import com.example.retail_loan_document_completeness_checker.controllers.ManifestImportController.ManifestImportRequest;
import com.example.retail_loan_document_completeness_checker.dto.DossierResponse;
import com.example.retail_loan_document_completeness_checker.dto.MarkStaleRequest;
import com.example.retail_loan_document_completeness_checker.dto.ReopenReviewRequest;
import com.example.retail_loan_document_completeness_checker.dto.RequestSupplementRequest;
import com.example.retail_loan_document_completeness_checker.dto.ReviewDocumentRequest;
import com.example.retail_loan_document_completeness_checker.dto.UpsertAiFieldsRequest;
import com.example.retail_loan_document_completeness_checker.dto.UploadDossierRequest;
import com.example.retail_loan_document_completeness_checker.dto.VerifyFieldsRequest;
import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.exceptions.SupplementRequestException;
import com.example.retail_loan_document_completeness_checker.models.AppUser;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.example.retail_loan_document_completeness_checker.models.DossierException;
import com.example.retail_loan_document_completeness_checker.models.DossierSnapshot;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.models.ExtractedFieldVerification;
import com.example.retail_loan_document_completeness_checker.repositories.AppUserRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierDecisionHistoryRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierExceptionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierSnapshotRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ExtractedFieldVerificationRepository;
import com.example.retail_loan_document_completeness_checker.security.ConfirmAuthorizationService;
import com.example.retail_loan_document_completeness_checker.security.ConfirmCaseScope;
import com.example.retail_loan_document_completeness_checker.security.DatabaseUserDetailsService;
import com.example.retail_loan_document_completeness_checker.security.DossierFileAuthorizationService;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import com.example.retail_loan_document_completeness_checker.security.LocalConfirmCaseScope;
import com.example.retail_loan_document_completeness_checker.security.PersistedDossierFileScope;
import com.example.retail_loan_document_completeness_checker.security.PiiMaskingUtil;
import com.example.retail_loan_document_completeness_checker.services.DossierService;
import com.example.retail_loan_document_completeness_checker.services.DossierSnapshotService;
import com.example.retail_loan_document_completeness_checker.services.DossierStaleService;
import com.example.retail_loan_document_completeness_checker.services.DossierSupplementService;
import com.example.retail_loan_document_completeness_checker.services.FieldVerificationService;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class Cat03SecurityAndPiiMaskingTest {

    private static final String SAMPLE_CCCD = "079099001234";
    private static final String SAMPLE_MASKED_CCCD = "079****1234";
    private static final String SAMPLE_SHA256 =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @AfterEach
    void cleanupRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    private Authentication auth(String username, String role, String... lenderAuthorities) {
        List<SimpleGrantedAuthority> authorities = new java.util.ArrayList<>();
        authorities.add(new SimpleGrantedAuthority(role));
        for (String lender : lenderAuthorities) {
            authorities.add(new SimpleGrantedAuthority(lender));
        }
        return new UsernamePasswordAuthenticationToken(username, "pw", authorities);
    }

    private Application app(String id, String lenderId, CompletenessStatus status) {
        Application a = new Application();
        a.setApplicationId(id);
        a.setLenderId(lenderId);
        a.setProductType("MORTGAGE");
        a.setApplicantName("Nguyen Van A");
        a.setCompletenessStatus(status);
        return a;
    }

    private DossierVersion version(int number) {
        DossierVersion v = new DossierVersion();
        v.setVersionNumber(number);
        v.setDossierVersionId("VER-" + number);
        v.setCreatedAt(Instant.now().minusSeconds(60));
        return v;
    }

    private DocType nonStatutoryDocType() {
        return Arrays.stream(DocType.values())
                .filter(t -> t != DocType.NATIONAL_ID && t != DocType.UNKNOWN)
                .findFirst()
                .orElse(DocType.UNKNOWN);
    }

    @SuppressWarnings("unchecked")
    private <T> ObjectProvider<T> providerOf(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    // ==================== NHÓM A: CHÉO LENDER_ID & AUDIT LOGS (01–06) ====================

    @Test
    void cat03_01_lenderResolverBlocksCrossLenderHeaderAndAmbiguousClaims() {
        LenderContextResolver resolver = new LenderContextResolver();
        Authentication vcb = auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB");

        DossierFileAccessException cross = assertThrows(
                DossierFileAccessException.class,
                () -> resolver.requireSameLender(vcb, "LENDER_BIDV")
        );
        assertEquals(HttpStatus.FORBIDDEN, cross.status());
        assertEquals("CROSS_LENDER_ACCESS_DENIED", cross.code());

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader(LenderContextResolver.LENDER_HEADER, "LENDER_BIDV");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));

        DossierFileAccessException mismatch = assertThrows(
                DossierFileAccessException.class,
                () -> resolver.resolveLenderId(vcb)
        );
        assertEquals("CROSS_LENDER_HEADER_MISMATCH", mismatch.code());

        RequestContextHolder.resetRequestAttributes();
        Authentication ambiguous = auth("dual_user", "ROLE_REVIEWER", "LENDER_VCB", "LENDER_BIDV");
        DossierFileAccessException ambEx = assertThrows(
                DossierFileAccessException.class,
                () -> resolver.resolveLenderId(ambiguous)
        );
        assertEquals(HttpStatus.FORBIDDEN, ambEx.status());
    }

    @Test
    void cat03_02_persistedFileScopeBlocksCrossLenderAdminAndForeignCustomer() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        PersistedDossierFileScope scope = new PersistedDossierFileScope(appRepo, new LenderContextResolver());

        Application bidvApp = app("APP-BIDV", "LENDER_BIDV", CompletenessStatus.REVIEW_NEEDED);
        Application defaultAliasApp = app("APP-DEF", "DEFAULT_LENDER", CompletenessStatus.REVIEW_NEEDED);
        defaultAliasApp.setOwnerSubject("customer_a");

        when(appRepo.findById("APP-BIDV")).thenReturn(Optional.of(bidvApp));
        when(appRepo.findById("APP-DEF")).thenReturn(Optional.of(defaultAliasApp));
        when(appRepo.findById("APP-NONE")).thenReturn(Optional.empty());

        assertFalse(scope.mayRead(auth("officer_vcb", "ROLE_OFFICER", "LENDER_VCB"), "APP-BIDV"));
        assertFalse(scope.mayRead(auth("admin", "ROLE_ADMIN", "LENDER_DEFAULT"), "APP-DEF"));
        assertFalse(scope.mayRead(auth("customer_b", "ROLE_CUSTOMER", "LENDER_DEFAULT"), "APP-DEF"));
        assertFalse(scope.mayRead(auth("customer_a", "ROLE_CUSTOMER", "LENDER_DEFAULT"), "APP-NONE"));
        assertTrue(scope.mayRead(auth("reviewer", "ROLE_REVIEWER", "LENDER_DEFAULT"), "APP-DEF"));
        assertTrue(scope.mayRead(auth("customer_a", "ROLE_CUSTOMER", "LENDER_DEFAULT"), "APP-DEF"));
    }

    @Test
    void cat03_03_dossierGetLatestCrossLenderThrows403AndSavesMaskedAuditLog() {
        DossierService dossierService = mock(DossierService.class);
        DossierFileAuthorizationService fileAuth = mock(DossierFileAuthorizationService.class);
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);

        DossierController controller = new DossierController(
                dossierService, mock(Validator.class), providerOf(null), providerOf(null),
                fileAuth, providerOf(null), providerOf(appRepo),
                providerOf(new LenderContextResolver()), providerOf(auditRepo)
        );

        Application vcbApp = app("APP-VCB-1", "LENDER_VCB", CompletenessStatus.REVIEW_NEEDED);
        when(appRepo.findById("APP-VCB-1")).thenReturn(Optional.of(vcbApp));
        Authentication bidder = auth(SAMPLE_CCCD, "ROLE_OFFICER", "LENDER_BIDV");
        doThrow(new DossierFileAccessException(
                HttpStatus.FORBIDDEN, "CROSS_LENDER_ACCESS_DENIED",
                "Denied for " + SAMPLE_CCCD))
                .when(fileAuth).requireRead(bidder, "APP-VCB-1");

        DossierFileAccessException ex = assertThrows(
                DossierFileAccessException.class,
                () -> controller.getLatest("APP-VCB-1", bidder)
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.status());

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditRepo).save(captor.capture());
        assertEquals("CROSS_LENDER_OR_READ_DENIED", captor.getValue().getAction());
        assertTrue(captor.getValue().getDetails().contains(SAMPLE_MASKED_CCCD));
        assertFalse(captor.getValue().getDetails().contains(SAMPLE_CCCD));
    }

    @Test
    void cat03_04_dossierListFiltersOutCrossLenderRecords() {
        DossierService dossierService = mock(DossierService.class);
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        DossierController controller = new DossierController(
                dossierService, mock(Validator.class), providerOf(null), providerOf(null),
                mock(DossierFileAuthorizationService.class), providerOf(null),
                providerOf(appRepo), providerOf(new LenderContextResolver()), providerOf(null)
        );

        DossierResponse vcbRes = mock(DossierResponse.class);
        when(vcbRes.applicationId()).thenReturn("APP-VCB");
        DossierResponse bidvRes = mock(DossierResponse.class);
        when(bidvRes.applicationId()).thenReturn("APP-BIDV");

        when(dossierService.getAllDossiers()).thenReturn(List.of(vcbRes, bidvRes));
        when(appRepo.findById("APP-VCB")).thenReturn(Optional.of(app("APP-VCB", "LENDER_VCB", CompletenessStatus.REVIEW_NEEDED)));
        when(appRepo.findById("APP-BIDV")).thenReturn(Optional.of(app("APP-BIDV", "LENDER_BIDV", CompletenessStatus.REVIEW_NEEDED)));

        List<DossierResponse> filtered = controller.getAllDossiers(null, auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB"));
        assertEquals(1, filtered.size());
        assertEquals("APP-VCB", filtered.get(0).applicationId());
    }

    @Test
    void cat03_05_manifestImportBlocksCrossLenderManifestAndIncompleteBatch() {
        DossierService dossierService = mock(DossierService.class);
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);
        ManifestImportController controller = new ManifestImportController(
                dossierService, appRepo, auditRepo, new LenderContextResolver()
        );

        Application bidvApp = app("APP-BIDV-9", "LENDER_BIDV", CompletenessStatus.REVIEW_NEEDED);
        when(appRepo.findById("APP-BIDV-9")).thenReturn(Optional.of(bidvApp));
        Authentication vcb = auth(SAMPLE_CCCD, "ROLE_OFFICER", "LENDER_VCB");

        ManifestImportRequest wrongManifest = new ManifestImportRequest(
                "LENDER_BIDV", "APP-BIDV-9", "MORTGAGE", "Nguyen Van A", "v1.0", "2026-12-21T00:00:00Z", 1
        );
        DossierFileAccessException ex1 = assertThrows(
                DossierFileAccessException.class,
                () -> controller.importManifest(wrongManifest, List.of(), vcb)
        );
        assertEquals("CROSS_LENDER_ACCESS_DENIED", ex1.code());

        ManifestImportRequest spoofedExisting = new ManifestImportRequest(
                "LENDER_VCB", "APP-BIDV-9", "MORTGAGE", "Nguyen Van A", "v1.0", "2026-12-21T00:00:00Z", 1
        );
        DossierFileAccessException ex2 = assertThrows(
                DossierFileAccessException.class,
                () -> controller.importManifest(spoofedExisting, List.of(), vcb)
        );
        assertEquals("CROSS_LENDER_ACCESS_DENIED", ex2.code());

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditRepo, times(2)).save(captor.capture());
        for (AuditLog logEntry : captor.getAllValues()) {
            assertEquals("CROSS_LENDER_ACCESS_DENIED", logEntry.getAction());
            assertTrue(logEntry.getDetails().contains(SAMPLE_MASKED_CCCD));
            assertFalse(logEntry.getDetails().contains(SAMPLE_CCCD));
        }

        ManifestImportRequest incomplete = new ManifestImportRequest(
                "LENDER_VCB", "APP-VCB-NEW", "MORTGAGE", "Nguyen Van A", "v1.0", "2026-12-21T00:00:00Z", 2
        );
        when(appRepo.findById("APP-VCB-NEW")).thenReturn(Optional.empty());
        ResponseEntity<?> badReq = controller.importManifest(incomplete, List.of(), vcb);
        assertEquals(HttpStatus.BAD_REQUEST, badReq.getStatusCode());
        ProblemDetail problem = (ProblemDetail) badReq.getBody();
        assertNotNull(problem);
        assertEquals("INCOMPLETE_MANIFEST_BATCH", problem.getProperties().get("code"));
    }

    @Test
    void cat03_06_stalePolicyChangedCrossLenderHttp403AndFallbackAuditPersisted() throws Exception {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);
        DossierStaleController staleController = new DossierStaleController(
                mock(DossierStaleService.class),
                providerOf(appRepo),
                providerOf(new LenderContextResolver())
        );
        ApiExceptionHandler advice = new ApiExceptionHandler(providerOf(appRepo), providerOf(auditRepo));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(staleController).setControllerAdvice(advice).build();

        Application vcbApp = app("APP-VCB-S", "LENDER_VCB", CompletenessStatus.READY_FOR_CREDIT_REVIEW);
        when(appRepo.findById("APP-VCB-S")).thenReturn(Optional.of(vcbApp));
        Authentication bidv = auth(SAMPLE_CCCD, "ROLE_OFFICER", "LENDER_BIDV");

        mvc.perform(post("/api/v1/dossiers/APP-VCB-S/stale/policy-changed")
                        .principal(bidv)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newPolicyVersion\":\"v2.0\",\"reasonDetail\":\"DMN updated\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CROSS_LENDER_ACCESS_DENIED"));

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditRepo).save(captor.capture());
        assertEquals("CROSS_LENDER_ACCESS_DENIED", captor.getValue().getAction());
        assertTrue(captor.getValue().getDetails().contains(SAMPLE_MASKED_CCCD));
        assertFalse(captor.getValue().getDetails().contains(SAMPLE_CCCD));
    }

    // ==================== NHÓM B: MAKER-CHECKER & TỰ DUYỆT NGOẠI LỆ (07–11) ====================

    @Test
    void cat03_07_exceptionCreateBlocksStatutoryNationalId() {
        DossierExceptionController controller = new DossierExceptionController(
                mock(ApplicationRepository.class),
                mock(DossierVersionRepository.class),
                mock(DossierExceptionRepository.class),
                mock(AuditLogRepository.class),
                new LenderContextResolver()
        );
        ResponseEntity<?> res = controller.create(
                "APP-1",
                new CreateExceptionRequest(DocType.NATIONAL_ID, "Missing ID", null, 7),
                auth("officer", "ROLE_OFFICER", "LENDER_DEFAULT")
        );
        assertEquals(HttpStatus.BAD_REQUEST, res.getStatusCode());
        assertEquals("STATUTORY_OBLIGATION_NON_WAIVABLE", ((ProblemDetail) res.getBody()).getProperties().get("code"));
    }

    @Test
    void cat03_08_exceptionDecideBlocksSelfApprovalAndAudits() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        DossierExceptionRepository exRepo = mock(DossierExceptionRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);
        DossierExceptionController controller = new DossierExceptionController(
                appRepo, mock(DossierVersionRepository.class), exRepo, auditRepo, new LenderContextResolver()
        );

        Application a = app("APP-EX-1", "LENDER_DEFAULT", CompletenessStatus.REVIEW_NEEDED);
        DossierException pending = new DossierException();
        pending.setExceptionId("EX-1");
        pending.setApplicationId("APP-EX-1");
        pending.setRequestedBy("checker");
        pending.setStatus(DossierException.Status.PENDING);
        pending.setExpiresAt(Instant.now().plus(Duration.ofDays(3)));

        when(appRepo.findByIdForUpdate("APP-EX-1")).thenReturn(Optional.of(a));
        when(exRepo.findById("EX-1")).thenReturn(Optional.of(pending));

        ResponseEntity<?> res = controller.decide(
                "APP-EX-1", "EX-1",
                new DecideExceptionRequest("APPROVED", "tu duyet"),
                auth("checker", "ROLE_CHECKER", "LENDER_DEFAULT")
        );
        assertEquals(HttpStatus.FORBIDDEN, res.getStatusCode());
        assertEquals("SELF_APPROVAL_DENIED", ((ProblemDetail) res.getBody()).getProperties().get("code"));

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditRepo).save(captor.capture());
        assertEquals("SELF_APPROVAL_DENIED", captor.getValue().getAction());
    }

    @Test
    void cat03_09_exceptionDecideBlocksNonCheckerAndAdminBypass() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);
        DossierExceptionController controller = new DossierExceptionController(
                appRepo, mock(DossierVersionRepository.class),
                mock(DossierExceptionRepository.class), auditRepo, new LenderContextResolver()
        );
        when(appRepo.findById("APP-EX-2")).thenReturn(Optional.of(app("APP-EX-2", "LENDER_DEFAULT", CompletenessStatus.REVIEW_NEEDED)));

        ResponseEntity<?> reviewerRes = controller.decide(
                "APP-EX-2", "EX-2",
                new DecideExceptionRequest("APPROVED", "ok"),
                auth("reviewer", "ROLE_REVIEWER", "LENDER_DEFAULT")
        );
        assertEquals(HttpStatus.FORBIDDEN, reviewerRes.getStatusCode());
        assertEquals("CHECKER_ROLE_REQUIRED", ((ProblemDetail) reviewerRes.getBody()).getProperties().get("code"));

        ResponseEntity<?> adminRes = controller.decide(
                "APP-EX-2", "EX-2",
                new DecideExceptionRequest("APPROVED", "admin bypass"),
                auth("admin", "ROLE_ADMIN", "LENDER_DEFAULT")
        );
        assertEquals(HttpStatus.FORBIDDEN, adminRes.getStatusCode());
        assertEquals("CHECKER_ROLE_REQUIRED", ((ProblemDetail) adminRes.getBody()).getProperties().get("code"));
        verify(auditRepo, times(2)).save(any(AuditLog.class));
    }

    @Test
    void cat03_10_exceptionDecideBlocksCrossLenderCheckerAndExpiredException() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        DossierExceptionRepository exRepo = mock(DossierExceptionRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);
        DossierExceptionController controller = new DossierExceptionController(
                appRepo, mock(DossierVersionRepository.class), exRepo, auditRepo, new LenderContextResolver()
        );

        Application vcbApp = app("APP-VCB-EX", "LENDER_VCB", CompletenessStatus.REVIEW_NEEDED);
        when(appRepo.findByIdForUpdate("APP-VCB-EX")).thenReturn(Optional.of(vcbApp));

        ResponseEntity<?> crossRes = controller.decide(
                "APP-VCB-EX", "EX-3",
                new DecideExceptionRequest("APPROVED", "cross lender"),
                auth("checker_bidv", "ROLE_CHECKER", "LENDER_BIDV")
        );
        assertEquals(HttpStatus.FORBIDDEN, crossRes.getStatusCode());
        assertEquals("CROSS_LENDER_ACCESS_DENIED", ((ProblemDetail) crossRes.getBody()).getProperties().get("code"));

        DossierException expired = new DossierException();
        expired.setExceptionId("EX-3");
        expired.setApplicationId("APP-VCB-EX");
        expired.setRequestedBy("officer_vcb");
        expired.setStatus(DossierException.Status.PENDING);
        expired.setExpiresAt(Instant.now().minusSeconds(60));
        when(exRepo.findById("EX-3")).thenReturn(Optional.of(expired));

        ResponseEntity<?> expRes = controller.decide(
                "APP-VCB-EX", "EX-3",
                new DecideExceptionRequest("APPROVED", "late"),
                auth("checker_vcb", "ROLE_CHECKER", "LENDER_VCB")
        );
        assertEquals(HttpStatus.CONFLICT, expRes.getStatusCode());
        assertEquals("EXCEPTION_EXPIRED", ((ProblemDetail) expRes.getBody()).getProperties().get("code"));
        assertEquals(DossierException.Status.EXPIRED, expired.getStatus());
    }

    @Test
    void cat03_11_exceptionDecideBlocksAlreadyResolvedAndMasksNoteOnApproval() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        DossierExceptionRepository exRepo = mock(DossierExceptionRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);
        DossierExceptionController controller = new DossierExceptionController(
                appRepo, mock(DossierVersionRepository.class), exRepo, auditRepo, new LenderContextResolver()
        );

        Application a = app("APP-EX-OK", "LENDER_DEFAULT", CompletenessStatus.REVIEW_NEEDED);
        when(appRepo.findByIdForUpdate("APP-EX-OK")).thenReturn(Optional.of(a));

        DossierException resolved = new DossierException();
        resolved.setExceptionId("EX-DONE");
        resolved.setApplicationId("APP-EX-OK");
        resolved.setStatus(DossierException.Status.APPROVED);
        when(exRepo.findById("EX-DONE")).thenReturn(Optional.of(resolved));

        ResponseEntity<?> conflict = controller.decide(
                "APP-EX-OK", "EX-DONE",
                new DecideExceptionRequest("REJECTED", "change mind"),
                auth("checker", "ROLE_CHECKER", "LENDER_DEFAULT")
        );
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        assertEquals("EXCEPTION_ALREADY_DECIDED", ((ProblemDetail) conflict.getBody()).getProperties().get("code"));

        DossierException pending = new DossierException();
        pending.setExceptionId("EX-NEW");
        pending.setApplicationId("APP-EX-OK");
        pending.setDocType(nonStatutoryDocType());
        pending.setRequestedBy("officer");
        pending.setStatus(DossierException.Status.PENDING);
        pending.setExpiresAt(Instant.now().plus(Duration.ofDays(5)));
        when(exRepo.findById("EX-NEW")).thenReturn(Optional.of(pending));

        ResponseEntity<?> ok = controller.decide(
                "APP-EX-OK", "EX-NEW",
                new DecideExceptionRequest("APPROVED", "Duyet cho " + SAMPLE_CCCD + " luong=30,000,000 VND"),
                auth("checker", "ROLE_CHECKER", "LENDER_DEFAULT")
        );
        assertEquals(HttpStatus.OK, ok.getStatusCode());

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditRepo).save(captor.capture());
        String details = captor.getValue().getDetails();
        assertTrue(details.contains(SAMPLE_MASKED_CCCD));
        assertTrue(details.contains("[REDACTED]"));
        assertFalse(details.contains(SAMPLE_CCCD));
        assertFalse(details.contains("30,000,000"));
    }

    // ==================== NHÓM C: VƯỢT QUYỀN ROLE, ADMIN BYPASS & UPLOAD (12–17) ====================

    @Test
    void cat03_12_confirmAuthBlocksAnonymousCheckerCustomerAdminAndMissingScope() {
        ConfirmAuthorizationService authService = new ConfirmAuthorizationService(providerOf(null));
        AnonymousAuthenticationToken anon = new AnonymousAuthenticationToken(
                "k", "anon", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS")));

        ConfirmException unauthEx = assertThrows(ConfirmException.class, () -> authService.requireAccess(anon, "APP-1"));
        assertEquals(HttpStatus.UNAUTHORIZED, unauthEx.status());
        assertEquals("CONFIRM_AUTHENTICATION_REQUIRED", unauthEx.code());

        for (Authentication bad : List.of(
                auth("checker", "ROLE_CHECKER", "LENDER_DEFAULT"),
                auth("customer", "ROLE_CUSTOMER", "LENDER_DEFAULT"),
                auth("admin", "ROLE_ADMIN", "LENDER_DEFAULT")
        )) {
            assertEquals(ConfirmAuthorizationService.Outcome.ROLE_DENIED, authService.evaluate(bad, "APP-1"));
        }

        assertEquals(ConfirmAuthorizationService.Outcome.CASE_SCOPE_UNVERIFIED,
                authService.evaluate(auth("reviewer", "ROLE_REVIEWER", "LENDER_DEFAULT"), "APP-1"));
        ConfirmException deniedEx = assertThrows(
                ConfirmException.class,
                () -> authService.requireAccess(auth("reviewer", "ROLE_REVIEWER", "LENDER_DEFAULT"), "APP-1")
        );
        assertEquals(HttpStatus.FORBIDDEN, deniedEx.status());
        assertEquals("CONFIRM_ACCESS_DENIED", deniedEx.code());
    }

    @Test
    void cat03_13_localConfirmCaseScopeBlocksAdminCheckerAndCrossLender() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        when(appRepo.findById("APP-VCB")).thenReturn(Optional.of(app("APP-VCB", "LENDER_VCB", CompletenessStatus.REVIEW_NEEDED)));

        ConfirmCaseScope scope = new LocalConfirmCaseScope(providerOf(appRepo), providerOf(new LenderContextResolver()));
        assertFalse(scope.mayConfirm(auth("admin", "ROLE_ADMIN", "LENDER_VCB"), "APP-VCB"));
        assertFalse(scope.mayConfirm(auth("checker_vcb", "ROLE_CHECKER", "LENDER_VCB"), "APP-VCB"));
        assertFalse(scope.mayConfirm(auth("officer_bidv", "ROLE_OFFICER", "LENDER_BIDV"), "APP-VCB"));
        assertTrue(scope.mayConfirm(auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB"), "APP-VCB"));
    }

    @Test
    void cat03_14_uploadBlocksUnauthenticatedAdminAndCheckerRoles() {
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);
        DossierController controller = new DossierController(
                mock(DossierService.class), mock(Validator.class), providerOf(null), providerOf(null),
                mock(DossierFileAuthorizationService.class), providerOf(null),
                providerOf(mock(ApplicationRepository.class)),
                providerOf(new LenderContextResolver()), providerOf(auditRepo)
        );
        UploadDossierRequest req = new UploadDossierRequest("APP-UP-1", "MORTGAGE", "Nguyen Van A");

        DossierFileAccessException unauth = assertThrows(
                DossierFileAccessException.class,
                () -> controller.upload(req, List.of(), null)
        );
        assertEquals(HttpStatus.UNAUTHORIZED, unauth.status());

        DossierFileAccessException adminEx = assertThrows(
                DossierFileAccessException.class,
                () -> controller.upload(req, List.of(), auth("admin", "ROLE_ADMIN", "LENDER_DEFAULT"))
        );
        assertEquals("UPLOAD_ROLE_DENIED", adminEx.code());

        DossierFileAccessException checkerEx = assertThrows(
                DossierFileAccessException.class,
                () -> controller.upload(req, List.of(), auth("checker", "ROLE_CHECKER", "LENDER_DEFAULT"))
        );
        assertEquals("UPLOAD_ROLE_DENIED", checkerEx.code());
    }

    @Test
    void cat03_15_uploadBlocksCustomerHijackingUnownedOrForeignDossier() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);
        DossierController controller = new DossierController(
                mock(DossierService.class), mock(Validator.class), providerOf(null), providerOf(null),
                mock(DossierFileAuthorizationService.class), providerOf(null),
                providerOf(appRepo), providerOf(new LenderContextResolver()), providerOf(auditRepo)
        );
        UploadDossierRequest req = new UploadDossierRequest("APP-OWN", "MORTGAGE", "Nguyen Van A");

        Application unowned = app("APP-OWN", "LENDER_DEFAULT", CompletenessStatus.REVIEW_NEEDED);
        unowned.setOwnerSubject(null);
        when(appRepo.findById("APP-OWN")).thenReturn(Optional.of(unowned));

        Authentication customer = auth("customer_a", "ROLE_CUSTOMER", "LENDER_DEFAULT");
        DossierFileAccessException ex1 = assertThrows(
                DossierFileAccessException.class,
                () -> controller.upload(req, List.of(), customer)
        );
        assertEquals("DOSSIER_ACCESS_DENIED", ex1.code());

        unowned.setOwnerSubject("customer_b");
        DossierFileAccessException ex2 = assertThrows(
                DossierFileAccessException.class,
                () -> controller.upload(req, List.of(), customer)
        );
        assertEquals("DOSSIER_ACCESS_DENIED", ex2.code());
        verify(auditRepo, times(2)).save(any(AuditLog.class));
    }

    @Test
    void cat03_16_supplementEndpointsBlockAdminCheckerAndCrossLender() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        when(appRepo.findById("APP-VCB")).thenReturn(Optional.of(app("APP-VCB", "LENDER_VCB", CompletenessStatus.REVIEW_NEEDED)));

        DossierSupplementController controller = new DossierSupplementController(
                mock(DossierSupplementService.class),
                providerOf(appRepo),
                providerOf(new LenderContextResolver())
        );

        DossierFileAccessException adminEx = assertThrows(
                DossierFileAccessException.class,
                () -> controller.requestSupplement("APP-VCB", mock(RequestSupplementRequest.class),
                        auth("admin", "ROLE_ADMIN", "LENDER_VCB"))
        );
        assertEquals("STAFF_ROLE_REQUIRED", adminEx.code());

        DossierFileAccessException crossEx = assertThrows(
                DossierFileAccessException.class,
                () -> controller.requestSupplement("APP-VCB", mock(RequestSupplementRequest.class),
                        auth("officer_bidv", "ROLE_OFFICER", "LENDER_BIDV"))
        );
        assertEquals("CROSS_LENDER_ACCESS_DENIED", crossEx.code());

        DossierFileAccessException custRead = assertThrows(
                DossierFileAccessException.class,
                () -> controller.getSupplementHistory("APP-VCB",
                        auth("customer", "ROLE_CUSTOMER", "LENDER_VCB"))
        );
        assertEquals("STAFF_ROLE_REQUIRED", custRead.code());
    }

    @Test
    void cat03_17_staleEndpointsBlockUnauthorizedRolesAndSpoofedLenderParam() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        when(appRepo.findById("APP-VCB")).thenReturn(Optional.of(app("APP-VCB", "LENDER_VCB", CompletenessStatus.READY_FOR_CREDIT_REVIEW)));

        DossierStaleController controller = new DossierStaleController(
                mock(DossierStaleService.class),
                providerOf(appRepo),
                providerOf(new LenderContextResolver())
        );

        DossierFileAccessException checkerInv = assertThrows(
                DossierFileAccessException.class,
                () -> controller.invalidate("APP-VCB", mock(MarkStaleRequest.class),
                        auth("checker_vcb", "ROLE_CHECKER", "LENDER_VCB"))
        );
        assertEquals("STALE_ACCESS_DENIED", checkerInv.code());

        DossierFileAccessException crossReopen = assertThrows(
                DossierFileAccessException.class,
                () -> controller.reopenReview("APP-VCB", mock(ReopenReviewRequest.class),
                        auth("officer_bidv", "ROLE_OFFICER", "LENDER_BIDV"))
        );
        assertEquals("CROSS_LENDER_ACCESS_DENIED", crossReopen.code());

        DossierFileAccessException spoofQuery = assertThrows(
                DossierFileAccessException.class,
                () -> controller.decisionHistory("APP-VCB", "LENDER_BIDV",
                        auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB"))
        );
        assertEquals("CROSS_LENDER_ACCESS_DENIED", spoofQuery.code());
    }

    // ==================== NHÓM D: STALE, CONFIRMED, VERSION CŨ & SNAPSHOT (18–22) ====================

    @Test
    void cat03_18_reviewDocumentBlocksConfirmedStaleAndAdminBypass() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);
        DossierController controller = new DossierController(
                mock(DossierService.class), mock(Validator.class), providerOf(null), providerOf(null),
                mock(DossierFileAuthorizationService.class), providerOf(null),
                providerOf(appRepo), providerOf(new LenderContextResolver()), providerOf(auditRepo)
        );
        Authentication reviewer = auth("reviewer", "ROLE_REVIEWER", "LENDER_DEFAULT");

        assertEquals("DOCUMENT_REVIEW_DENIED", assertThrows(
                DossierFileAccessException.class,
                () -> controller.reviewDocument("APP-R", "F-1", mock(ReviewDocumentRequest.class),
                        auth("admin", "ROLE_ADMIN", "LENDER_DEFAULT"))
        ).code());

        when(appRepo.findById("APP-R")).thenReturn(Optional.of(app("APP-R", "LENDER_DEFAULT", CompletenessStatus.READY_FOR_CREDIT_REVIEW)));
        assertEquals("DOSSIER_ALREADY_CONFIRMED_REOPEN_REQUIRED", assertThrows(
                ConfirmException.class,
                () -> controller.reviewDocument("APP-R", "F-1", mock(ReviewDocumentRequest.class), reviewer)
        ).code());

        when(appRepo.findById("APP-R")).thenReturn(Optional.of(app("APP-R", "LENDER_DEFAULT", CompletenessStatus.STALE)));
        assertEquals("DOSSIER_STALE_RECONFIRM_REQUIRED", assertThrows(
                ConfirmException.class,
                () -> controller.reviewDocument("APP-R", "F-1", mock(ReviewDocumentRequest.class), reviewer)
        ).code());
    }

    @Test
    void cat03_19_exceptionCreateAndDecideBlockStaleAndConfirmedDossiers() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);
        DossierExceptionController controller = new DossierExceptionController(
                appRepo, mock(DossierVersionRepository.class),
                mock(DossierExceptionRepository.class), auditRepo, new LenderContextResolver()
        );
        CreateExceptionRequest createReq = new CreateExceptionRequest(nonStatutoryDocType(), "Basis", null, 7);

        when(appRepo.findByIdForUpdate("APP-S")).thenReturn(Optional.of(app("APP-S", "LENDER_DEFAULT", CompletenessStatus.READY_FOR_CREDIT_REVIEW)));
        ResponseEntity<?> createConfirmed = controller.create("APP-S", createReq, auth("officer", "ROLE_OFFICER", "LENDER_DEFAULT"));
        assertEquals(HttpStatus.CONFLICT, createConfirmed.getStatusCode());
        assertEquals("DOSSIER_ALREADY_CONFIRMED_REOPEN_REQUIRED", ((ProblemDetail) createConfirmed.getBody()).getProperties().get("code"));

        when(appRepo.findByIdForUpdate("APP-S")).thenReturn(Optional.of(app("APP-S", "LENDER_DEFAULT", CompletenessStatus.STALE)));
        ResponseEntity<?> createStale = controller.create("APP-S", createReq, auth("officer", "ROLE_OFFICER", "LENDER_DEFAULT"));
        assertEquals(HttpStatus.CONFLICT, createStale.getStatusCode());
        assertEquals("DOSSIER_STALE_RECONFIRM_REQUIRED", ((ProblemDetail) createStale.getBody()).getProperties().get("code"));

        ResponseEntity<?> decideStale = controller.decide("APP-S", "EX-1",
                new DecideExceptionRequest("APPROVED", "ok"),
                auth("checker", "ROLE_CHECKER", "LENDER_DEFAULT"));
        assertEquals(HttpStatus.CONFLICT, decideStale.getStatusCode());
        assertEquals("DOSSIER_STALE_RECONFIRM_REQUIRED", ((ProblemDetail) decideStale.getBody()).getProperties().get("code"));
    }

    @Test
    void cat03_20_fieldVerificationBlocksStaleConfirmedOutdatedVersionAndIncompleteActor() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        DossierVersionRepository verRepo = mock(DossierVersionRepository.class);
        ExtractedFieldVerificationRepository fieldRepo = mock(ExtractedFieldVerificationRepository.class);
        FieldVerificationService service = new FieldVerificationService(
                appRepo, verRepo, fieldRepo, mock(AuditLogRepository.class), new LenderContextResolver()
        );
        Authentication reviewer = auth("reviewer", "ROLE_REVIEWER", "LENDER_DEFAULT");
        UpsertAiFieldsRequest aiReq = new UpsertAiFieldsRequest(1, List.of(
                new UpsertAiFieldsRequest.AiExtractedField("F-1", "NATIONAL_ID", "id_number", "CCCD", "079099001234", "079099001234", 1, 0.9)
        ));
        VerifyFieldsRequest verifyReq = new VerifyFieldsRequest(1, List.of(
                new VerifyFieldsRequest.FieldDecision("id_number", "079099001234", "VERIFIED")
        ));

        when(appRepo.findByIdForUpdate("APP-F")).thenReturn(Optional.of(app("APP-F", "LENDER_DEFAULT", CompletenessStatus.STALE)));
        assertEquals("DOSSIER_STALE_RECONFIRM_REQUIRED", assertThrows(
                ConfirmException.class, () -> service.saveAiExtractedFields("APP-F", aiReq, reviewer)).code());
        assertEquals("DOSSIER_STALE_RECONFIRM_REQUIRED", assertThrows(
                ConfirmException.class, () -> service.verifyFields("APP-F", verifyReq, reviewer)).code());

        when(appRepo.findByIdForUpdate("APP-F")).thenReturn(Optional.of(app("APP-F", "LENDER_DEFAULT", CompletenessStatus.READY_FOR_CREDIT_REVIEW)));
        assertEquals("DOSSIER_ALREADY_CONFIRMED_REOPEN_REQUIRED", assertThrows(
                ConfirmException.class, () -> service.verifyFields("APP-F", verifyReq, reviewer)).code());

        when(appRepo.findByIdForUpdate("APP-F")).thenReturn(Optional.of(app("APP-F", "LENDER_DEFAULT", CompletenessStatus.REVIEW_NEEDED)));
        when(verRepo.findByApplicationApplicationIdAndVersionNumber("APP-F", 1)).thenReturn(Optional.of(version(1)));
        when(verRepo.findFirstByApplicationApplicationIdOrderByVersionNumberDesc("APP-F")).thenReturn(Optional.of(version(2)));
        assertEquals("STALE_DOSSIER_VERSION", assertThrows(
                ConfirmException.class, () -> service.verifyFields("APP-F", verifyReq, reviewer)).code());

        ExtractedFieldVerification missingActor = new ExtractedFieldVerification();
        missingActor.setLenderId("LENDER_DEFAULT");
        missingActor.setVerificationStatus("VERIFIED");
        missingActor.setVerifiedValue("079099001234");
        missingActor.setVerifiedBy(null);
        missingActor.setVerifiedAt(null);
        when(appRepo.findById("APP-F")).thenReturn(Optional.of(app("APP-F", "LENDER_DEFAULT", CompletenessStatus.REVIEW_NEEDED)));
        when(fieldRepo.findByApplicationIdAndDossierVersionOrderByPageNumberAscFieldKeyAsc("APP-F", 2))
                .thenReturn(List.of(missingActor));
        assertFalse(service.isHumanVerificationComplete("APP-F", 2));
    }

    @Test
    void cat03_21_fieldVerificationPhase1ValidationPreventsPartialSave() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        DossierVersionRepository verRepo = mock(DossierVersionRepository.class);
        ExtractedFieldVerificationRepository fieldRepo = mock(ExtractedFieldVerificationRepository.class);
        FieldVerificationService service = new FieldVerificationService(
                appRepo, verRepo, fieldRepo, mock(AuditLogRepository.class), new LenderContextResolver()
        );

        when(appRepo.findByIdForUpdate("APP-ATOMIC")).thenReturn(Optional.of(app("APP-ATOMIC", "LENDER_DEFAULT", CompletenessStatus.REVIEW_NEEDED)));
        when(verRepo.findByApplicationApplicationIdAndVersionNumber("APP-ATOMIC", 1)).thenReturn(Optional.of(version(1)));
        when(verRepo.findFirstByApplicationApplicationIdOrderByVersionNumberDesc("APP-ATOMIC")).thenReturn(Optional.of(version(1)));

        ExtractedFieldVerification f1 = new ExtractedFieldVerification();
        f1.setFieldKey("id_number");
        f1.setLenderId("LENDER_DEFAULT");
        f1.setNormalizedValue("079099001234");
        when(fieldRepo.findByApplicationIdAndDossierVersionAndFieldKey("APP-ATOMIC", 1, "id_number")).thenReturn(Optional.of(f1));
        when(fieldRepo.findByApplicationIdAndDossierVersionAndFieldKey("APP-ATOMIC", 1, "missing_key")).thenReturn(Optional.empty());

        VerifyFieldsRequest mixedBatch = new VerifyFieldsRequest(1, List.of(
                new VerifyFieldsRequest.FieldDecision("id_number", "079099001234", "VERIFIED"),
                new VerifyFieldsRequest.FieldDecision("missing_key", "abc", "VERIFIED")
        ));
        assertThrows(IllegalArgumentException.class,
                () -> service.verifyFields("APP-ATOMIC", mixedBatch, auth("reviewer", "ROLE_REVIEWER", "LENDER_DEFAULT")));
        verify(fieldRepo, never()).save(any());
    }

    @Test
    void cat03_22_snapshotSealAndVerifyBlockStaleConfirmedCrossLenderAndUnsealed() {
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        DossierVersionRepository verRepo = mock(DossierVersionRepository.class);
        ExtractedFieldVerificationRepository fieldRepo = mock(ExtractedFieldVerificationRepository.class);
        DossierSnapshotRepository snapRepo = mock(DossierSnapshotRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);
        DossierSnapshotService service = new DossierSnapshotService(
                appRepo, verRepo, fieldRepo, snapRepo, mock(DossierDecisionHistoryRepository.class),
                auditRepo, mock(FieldVerificationService.class), new LenderContextResolver()
        );
        Authentication vcb = auth("reviewer_vcb", "ROLE_REVIEWER", "LENDER_VCB");

        when(appRepo.findByIdForUpdate("APP-SNAP")).thenReturn(Optional.of(app("APP-SNAP", "LENDER_VCB", CompletenessStatus.STALE)));
        assertEquals("DOSSIER_STALE_RECONFIRM_REQUIRED", assertThrows(
                ConfirmException.class, () -> service.sealSnapshot("APP-SNAP", 1, vcb)).code());

        when(appRepo.findByIdForUpdate("APP-SNAP")).thenReturn(Optional.of(app("APP-SNAP", "LENDER_VCB", CompletenessStatus.READY_FOR_CREDIT_REVIEW)));
        assertEquals("DOSSIER_ALREADY_CONFIRMED_REOPEN_REQUIRED", assertThrows(
                ConfirmException.class, () -> service.sealSnapshot("APP-SNAP", 1, vcb)).code());

        when(appRepo.findByIdForUpdate("APP-SNAP")).thenReturn(Optional.of(app("APP-SNAP", "LENDER_BIDV", CompletenessStatus.REVIEW_NEEDED)));
        assertEquals("CROSS_LENDER_ACCESS_DENIED", assertThrows(
                DossierFileAccessException.class, () -> service.sealSnapshot("APP-SNAP", 1, vcb)).code());

        when(appRepo.findById("APP-SNAP")).thenReturn(Optional.of(app("APP-SNAP", "LENDER_VCB", CompletenessStatus.REVIEW_NEEDED)));
        when(verRepo.findByApplicationApplicationIdAndVersionNumber("APP-SNAP", 1)).thenReturn(Optional.of(version(1)));
        when(fieldRepo.findByApplicationIdAndDossierVersionOrderByPageNumberAscFieldKeyAsc("APP-SNAP", 1)).thenReturn(List.of());
        DossierSnapshot draft = new DossierSnapshot();
        draft.setSnapshotId("SNAP-1");
        draft.setApplicationId("APP-SNAP");
        draft.setDossierVersion(1);
        draft.setLenderId("LENDER_VCB");
        draft.setSnapshotSha256(SAMPLE_SHA256);
        draft.setStatus("DRAFT");
        when(snapRepo.findByApplicationIdAndDossierVersion("APP-SNAP", 1)).thenReturn(Optional.of(draft));

        Object verifyRes = service.verifySnapshot("APP-SNAP", 1, vcb);
        assertTrue(verifyRes.toString().contains("Snapshot is not SEALED"));
    }

    // ==================== NHÓM E: XÁC THỰC, ĐĂNG KÝ & SEED USER (23–25) ====================

    @Test
    void cat03_23_databaseUserDetailsRespectsSeedFlagAndOmitsCccdDemoUser() {
        AppUserRepository repoNoSeed = mock(AppUserRepository.class);
        new DatabaseUserDetailsService(repoNoSeed, false);
        verify(repoNoSeed, never()).save(any());

        AppUserRepository repoSeed = mock(AppUserRepository.class);
        when(repoSeed.existsById(anyString())).thenReturn(false);
        new DatabaseUserDetailsService(repoSeed, true);

        ArgumentCaptor<AppUser> captor = ArgumentCaptor.forClass(AppUser.class);
        verify(repoSeed, atLeastOnce()).save(captor.capture());
        assertTrue(captor.getAllValues().stream().noneMatch(u -> SAMPLE_CCCD.equals(u.getUsername())));
    }

    @Test
    void cat03_24_databaseUserDetailsMasksMissingCccdAndEncodesPassword() {
        AppUserRepository userRepo = mock(AppUserRepository.class);
        when(userRepo.findById(SAMPLE_CCCD)).thenReturn(Optional.empty());
        DatabaseUserDetailsService service = new DatabaseUserDetailsService(userRepo, false);

        UsernameNotFoundException ex = assertThrows(
                UsernameNotFoundException.class,
                () -> service.loadUserByUsername(SAMPLE_CCCD)
        );
        assertTrue(ex.getMessage().contains(SAMPLE_MASKED_CCCD));
        assertFalse(ex.getMessage().contains(SAMPLE_CCCD));

        service.registerCustomer(SAMPLE_CCCD, "StrongPass1!", "Nguyen Van A", "0901234567");
        ArgumentCaptor<AppUser> captor = ArgumentCaptor.forClass(AppUser.class);
        verify(userRepo).save(captor.capture());
        AppUser saved = captor.getValue();
        assertEquals("CUSTOMER", saved.getRole());
        assertEquals(LenderContextResolver.DEFAULT_LENDER_ID, saved.getLenderId());
        assertNotEquals("StrongPass1!", saved.getPasswordHash());
        assertFalse(saved.getPasswordHash().startsWith("{noop}"));
    }

    @Test
    void cat03_25_authRegistrationRejectsInvalidPhoneAndEncodesPasswordWithoutNoop() {
        InMemoryUserDetailsManager manager = new InMemoryUserDetailsManager();
        AuthRegistrationController controller = new AuthRegistrationController(manager);

        ResponseEntity<?> badPhone = controller.register(new RegisterCustomerRequest(
                "079099001235", "Nguyen Van B", "--- --- ---", "StrongPass1!"
        ));
        assertEquals(HttpStatus.BAD_REQUEST, badPhone.getStatusCode());
        assertEquals("INVALID_PHONE", ((ProblemDetail) badPhone.getBody()).getProperties().get("code"));

        ResponseEntity<?> ok = controller.register(new RegisterCustomerRequest(
                "079099001235", "Nguyen Van B", "0901234567", "StrongPass1!"
        ));
        assertEquals(HttpStatus.CREATED, ok.getStatusCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) ok.getBody();
        assertEquals("CUSTOMER", body.get("role"));
        assertEquals(LenderContextResolver.DEFAULT_LENDER_ID, body.get("lenderId"));

        UserDetails created = manager.loadUserByUsername("079099001235");
        assertNotEquals("StrongPass1!", created.getPassword());
        assertFalse(created.getPassword().startsWith("{noop}"));
    }

    // ==================== NHÓM F: PII MASKING, ERROR HANDLERS & AUDIT LOGS (26–30) ====================

    @Test
    void cat03_26_piiMaskingMasksCccdCmndPhoneSeparatedDigitsAndEmail() {
        assertEquals("079****1234", PiiMaskingUtil.maskIdentifier("079099001234"));
        assertEquals("079****1234", PiiMaskingUtil.maskIdentifier("079 099 001234"));
        assertEquals("12****89", PiiMaskingUtil.maskIdentifier("123456789"));
        assertEquals("090****567", PiiMaskingUtil.maskIdentifier("0901234567"));

        String masked = PiiMaskingUtil.maskText("CCCD 079 099 001234 email=nguyen.van.a@example.com");
        assertFalse(masked.contains("079 099 001234"));
        assertFalse(masked.contains("nguyen.van.a@example.com"));
        assertTrue(masked.contains("n***@example.com"));
    }

    @Test
    void cat03_27_piiMaskingMasksSecretsAccountAndSalaryWithoutBreakingPlainLabel() {
        String maskedPwd = PiiMaskingUtil.maskText("password=\"Secret Pass 123\"; mật khẩu: myPwd!99");
        assertFalse(maskedPwd.contains("Secret Pass 123"));
        assertFalse(maskedPwd.contains("myPwd!99"));
        assertTrue(maskedPwd.contains("[REDACTED]"));

        String maskedAuth = PiiMaskingUtil.maskText("Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.token");
        assertFalse(maskedAuth.contains("eyJhbGciOiJIUzI1NiJ9"));
        assertTrue(maskedAuth.contains("Bearer [REDACTED]"));

        String maskedFinance = PiiMaskingUtil.maskText("stk=19034567890123; luong=25,000,000 VND; Chi phí 15,000,000 VND");
        assertFalse(maskedFinance.contains("19034567890123"));
        assertFalse(maskedFinance.contains("25,000,000"));
        assertFalse(maskedFinance.contains("15,000,000"));
        assertTrue(maskedFinance.contains("[REDACTED_AMOUNT]"));

        assertEquals("bảng lương 2026", PiiMaskingUtil.maskText("bảng lương 2026"));
    }

    @Test
    void cat03_28_piiMaskingPreservesSha256WhileMaskingAdjacentPii() {
        String raw = "CCCD=" + SAMPLE_CCCD + ";SHA-256=" + SAMPLE_SHA256 + ";phone=0901234567";
        String masked = PiiMaskingUtil.maskText(raw);
        assertTrue(masked.contains("SHA-256=" + SAMPLE_SHA256));
        assertTrue(masked.contains(SAMPLE_MASKED_CCCD));
        assertTrue(masked.contains("090****567"));
        assertFalse(masked.contains(SAMPLE_CCCD));
        assertFalse(masked.contains("0901234567"));
    }

    @Test
    void cat03_29_exceptionHandlerMasksDetailAndExportMasksActorId() {
        SupplementRequestException supEx = mock(SupplementRequestException.class);
        when(supEx.getStatus()).thenReturn(HttpStatus.BAD_REQUEST);
        when(supEx.getCode()).thenReturn("INVALID_SUPPLEMENT");
        when(supEx.getMessage()).thenReturn("CCCD " + SAMPLE_CCCD + " luong=25,000,000 VND");

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/dossiers/APP-1/request-supplement");
        ResponseEntity<ProblemDetail> errRes = new DossierSupplementExceptionHandler().handleSupplementException(supEx, req);
        String detail = errRes.getBody().getDetail();
        assertTrue(detail.contains(SAMPLE_MASKED_CCCD));
        assertFalse(detail.contains(SAMPLE_CCCD));
        assertFalse(detail.contains("25,000,000"));

        DossierService dossierService = mock(DossierService.class);
        DossierController controller = new DossierController(
                dossierService, mock(Validator.class), providerOf(null), providerOf(null),
                mock(DossierFileAuthorizationService.class), providerOf(null),
                providerOf(null), providerOf(null), providerOf(null)
        );
        controller.exportEvidencePackage("APP-1", auth(SAMPLE_CCCD, "ROLE_OFFICER", "LENDER_DEFAULT"));
        verify(dossierService).exportEvidencePackage(eq("APP-1"), eq(SAMPLE_MASKED_CCCD));
    }

    @Test
    void cat03_30_manifestImportAndExceptionCreateMaskAllFreeTextInAuditLogs() {
        DossierService dossierService = mock(DossierService.class);
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);

        Application a = app("APP-M1", "LENDER_DEFAULT", CompletenessStatus.REVIEW_NEEDED);
        DossierResponse dr = mock(DossierResponse.class);
        when(dr.applicationId()).thenReturn("APP-M1");
        when(appRepo.findById("APP-M1")).thenReturn(Optional.of(a));
        when(dossierService.upload(any(), any())).thenReturn(dr);

        ManifestImportController manifestController = new ManifestImportController(
                dossierService, appRepo, auditRepo, new LenderContextResolver()
        );
        MockMultipartFile file = new MockMultipartFile(
                "files", "doc.pdf", MediaType.APPLICATION_PDF_VALUE, "pdf".getBytes(StandardCharsets.UTF_8)
        );
        ManifestImportRequest manifestReq = new ManifestImportRequest(
                "LENDER_DEFAULT", "APP-M1", "MORTGAGE", "Nguyen Van A",
                "v2.0;password=Pass!23", "2026-12-21T07:00:00Z", 1
        );
        ResponseEntity<?> importRes = manifestController.importManifest(
                manifestReq, List.of(file), auth(SAMPLE_CCCD, "ROLE_OFFICER", "LENDER_DEFAULT")
        );
        assertEquals(HttpStatus.CREATED, importRes.getStatusCode());

        DossierVersionRepository verRepo = mock(DossierVersionRepository.class);
        when(appRepo.findByIdForUpdate("APP-M1")).thenReturn(Optional.of(a));
        when(verRepo.findFirstByApplicationApplicationIdOrderByVersionNumberDesc("APP-M1"))
                .thenReturn(Optional.of(version(1)));

        DossierExceptionController exController = new DossierExceptionController(
                appRepo, verRepo, mock(DossierExceptionRepository.class), auditRepo, new LenderContextResolver()
        );
        ResponseEntity<?> exRes = exController.create(
                "APP-M1",
                new CreateExceptionRequest(nonStatutoryDocType(),
                        "Mien giam tam cho khach " + SAMPLE_CCCD + " luong=25,000,000 VND", null, 7),
                auth(SAMPLE_CCCD, "ROLE_OFFICER", "LENDER_DEFAULT")
        );
        assertEquals(HttpStatus.CREATED, exRes.getStatusCode());

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditRepo, times(2)).save(captor.capture());
        for (AuditLog logEntry : captor.getAllValues()) {
            String details = logEntry.getDetails();
            assertFalse(details.contains(SAMPLE_CCCD));
            assertFalse(details.contains("Pass!23"));
            assertFalse(details.contains("25,000,000"));
        }
    }
}
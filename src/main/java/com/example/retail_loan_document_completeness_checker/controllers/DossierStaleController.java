package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.dto.DecisionHistoryItem;
import com.example.retail_loan_document_completeness_checker.dto.MarkStaleRequest;
import com.example.retail_loan_document_completeness_checker.dto.ReopenReviewRequest;
import com.example.retail_loan_document_completeness_checker.dto.StaleStatusResponse;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import com.example.retail_loan_document_completeness_checker.security.PersistedDossierFileScope;
import com.example.retail_loan_document_completeness_checker.services.DossierStaleService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Validated
@RestController
@RequestMapping("/api/v1/dossiers")
public class DossierStaleController {

    private final DossierStaleService staleService;
    private final ObjectProvider<ApplicationRepository> applicationRepositories;
    private final ObjectProvider<LenderContextResolver> lenderContextResolvers;

    @Autowired
    public DossierStaleController(
            DossierStaleService staleService,
            ObjectProvider<ApplicationRepository> applicationRepositories,
            ObjectProvider<LenderContextResolver> lenderContextResolvers
    ) {
        this.staleService = staleService;
        this.applicationRepositories = applicationRepositories;
        this.lenderContextResolvers = lenderContextResolvers;
    }

    public DossierStaleController(DossierStaleService staleService) {
        this(staleService, null, null);
    }

    public record PolicyChangedRequest(
            @NotBlank @Size(max = 50) String newPolicyVersion,
            @Size(max = 500) String reasonDetail
    ) {}

    @PostMapping(value = "/{applicationId}/invalidate", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<StaleStatusResponse> invalidate(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @Valid @RequestBody MarkStaleRequest request,
            Authentication authentication
    ) {
        requireStaffWrite(authentication);
        requireSameLenderIfPresent(authentication, applicationId);
        return ResponseEntity.ok(staleService.markStale(applicationId, request, authentication));
    }

    @PostMapping(value = "/{applicationId}/reopen-review", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<StaleStatusResponse> reopenReview(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @Valid @RequestBody ReopenReviewRequest request,
            Authentication authentication
    ) {
        requireStaffWrite(authentication);
        requireSameLenderIfPresent(authentication, applicationId);
        return ResponseEntity.ok(staleService.reopenReview(applicationId, request, authentication));
    }

    @PostMapping(value = "/{applicationId}/stale/policy-changed", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> policyChanged(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @Valid @RequestBody PolicyChangedRequest request,
            Authentication authentication
    ) {
        requireStaffWrite(authentication);
        requireSameLenderIfPresent(authentication, applicationId);
        return staleService.triggerPolicyVersionChanged(
                        applicationId, request.newPolicyVersion(), request.reasonDetail(), authentication)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.ok(Map.of(
                        "applicationId", applicationId,
                        "markedStale", false,
                        "reason", "Dossier is not READY_FOR_CREDIT_REVIEW"
                )));
    }

    @PostMapping("/{applicationId}/stale/check-expired")
    public ResponseEntity<?> checkExpired(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            Authentication authentication
    ) {
        requireStaffWrite(authentication);
        requireSameLenderIfPresent(authentication, applicationId);
        return staleService.checkAndMarkExpiredExceptions(applicationId, authentication)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.ok(Map.of(
                        "applicationId", applicationId,
                        "markedStale", false,
                        "reason", "No active approved exception expired on a READY_FOR_CREDIT_REVIEW dossier"
                )));
    }

    @GetMapping("/{applicationId}/decision-history")
    public ResponseEntity<List<DecisionHistoryItem>> decisionHistory(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @RequestParam(name = "lenderId", required = false) String lenderId,
            Authentication authentication
    ) {
        requireStaffRead(authentication);
        requireSameLenderIfPresent(authentication, applicationId);
        if (lenderId != null && !lenderId.isBlank()) {
            requireMatchingRequestedLender(authentication, lenderId.trim());
        }
        return ResponseEntity.ok(staleService.getDecisionHistory(applicationId, lenderId, authentication));
    }

    private void requireSameLenderIfPresent(Authentication authentication, String applicationId) {
        if (applicationRepositories == null || lenderContextResolvers == null) {
            return;
        }
        ApplicationRepository appRepo = applicationRepositories.getIfAvailable();
        LenderContextResolver resolver = lenderContextResolvers.getIfAvailable();
        if (appRepo == null || resolver == null) {
            return;
        }
        Application app = appRepo.findById(applicationId).orElse(null);
        if (app != null) {
            resolver.requireSameLender(authentication, app.getLenderId());
        }
    }

    private void requireMatchingRequestedLender(Authentication authentication, String requestedLenderId) {
        if (lenderContextResolvers == null) {
            return;
        }
        LenderContextResolver resolver = lenderContextResolvers.getIfAvailable();
        if (resolver != null) {
            resolver.requireSameLender(authentication, requestedLenderId);
        }
    }

    private void requireStaffWrite(Authentication authentication) {
        if (!PersistedDossierFileScope.isIdentified(authentication)) {
            throw new DossierFileAccessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to update dossier STALE state"
            );
        }
        boolean allowed = PersistedDossierFileScope.hasRole(authentication, "OFFICER")
                || PersistedDossierFileScope.hasRole(authentication, "REVIEWER");
        if (!allowed) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "STALE_ACCESS_DENIED",
                    "Only OFFICER or REVIEWER can invalidate or reopen dossiers"
            );
        }
    }

    private void requireStaffRead(Authentication authentication) {
        if (!PersistedDossierFileScope.isIdentified(authentication)) {
            throw new DossierFileAccessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to access decision history"
            );
        }
        boolean allowed = PersistedDossierFileScope.hasRole(authentication, "OFFICER")
                || PersistedDossierFileScope.hasRole(authentication, "REVIEWER")
                || PersistedDossierFileScope.hasRole(authentication, "CHECKER");
        if (!allowed) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "STALE_ACCESS_DENIED",
                    "Only OFFICER, REVIEWER, or CHECKER can access decision history"
            );
        }
    }
}
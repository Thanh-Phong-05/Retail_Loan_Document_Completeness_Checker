package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.dto.RequestSupplementRequest;
import com.example.retail_loan_document_completeness_checker.dto.RequestSupplementResponse;
import com.example.retail_loan_document_completeness_checker.dto.SupplementRequestHistoryItem;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import com.example.retail_loan_document_completeness_checker.security.PersistedDossierFileScope;
import com.example.retail_loan_document_completeness_checker.services.DossierSupplementService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Validated
@RestController
@RequestMapping("/api/v1/dossiers")
public class DossierSupplementController {

    private final DossierSupplementService dossierSupplementService;
    private final ObjectProvider<ApplicationRepository> applicationRepositories;
    private final ObjectProvider<LenderContextResolver> lenderContextResolvers;

    @Autowired
    public DossierSupplementController(
            DossierSupplementService dossierSupplementService,
            ObjectProvider<ApplicationRepository> applicationRepositories,
            ObjectProvider<LenderContextResolver> lenderContextResolvers
    ) {
        this.dossierSupplementService = dossierSupplementService;
        this.applicationRepositories = applicationRepositories;
        this.lenderContextResolvers = lenderContextResolvers;
    }

    public DossierSupplementController(DossierSupplementService dossierSupplementService) {
        this(dossierSupplementService, null, null);
    }

    @PostMapping("/{applicationId}/request-supplement")
    public ResponseEntity<RequestSupplementResponse> requestSupplement(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @Valid @RequestBody RequestSupplementRequest request,
            Authentication authentication) {
        if (!PersistedDossierFileScope.isIdentified(authentication)) {
            throw new DossierFileAccessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to request supplementary documents"
            );
        }
        boolean allowed = PersistedDossierFileScope.hasRole(authentication, "OFFICER")
                || PersistedDossierFileScope.hasRole(authentication, "REVIEWER");
        if (!allowed) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "STAFF_ROLE_REQUIRED",
                    "Only OFFICER or REVIEWER can request supplementary documents"
            );
        }
        enforceSameLenderIfPresent(applicationId, authentication);
        RequestSupplementResponse response =
                dossierSupplementService.requestSupplement(applicationId, request, authentication);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{applicationId}/supplement-requests")
    public ResponseEntity<List<SupplementRequestHistoryItem>> getSupplementHistory(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            Authentication authentication) {
        if (!PersistedDossierFileScope.isIdentified(authentication)) {
            throw new DossierFileAccessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to view supplement request history"
            );
        }
        boolean allowed = PersistedDossierFileScope.hasRole(authentication, "OFFICER")
                || PersistedDossierFileScope.hasRole(authentication, "REVIEWER")
                || PersistedDossierFileScope.hasRole(authentication, "CHECKER");
        if (!allowed) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "STAFF_ROLE_REQUIRED",
                    "Only OFFICER, REVIEWER, or CHECKER can view supplement request history"
            );
        }
        enforceSameLenderIfPresent(applicationId, authentication);
        return ResponseEntity.ok(dossierSupplementService.getSupplementHistory(applicationId));
    }

    public ResponseEntity<List<SupplementRequestHistoryItem>> getSupplementHistory(String applicationId) {
        return ResponseEntity.ok(dossierSupplementService.getSupplementHistory(applicationId));
    }

    private void enforceSameLenderIfPresent(String applicationId, Authentication authentication) {
        ApplicationRepository appRepo = applicationRepositories != null ? applicationRepositories.getIfAvailable() : null;
        LenderContextResolver resolver = lenderContextResolvers != null ? lenderContextResolvers.getIfAvailable() : null;
        if (appRepo != null && resolver != null) {
            Application app = appRepo.findById(applicationId).orElse(null);
            if (app != null) {
                resolver.requireSameLender(authentication, app.getLenderId());
            }
        }
    }
}
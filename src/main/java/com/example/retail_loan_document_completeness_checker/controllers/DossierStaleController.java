package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.dto.DecisionHistoryItem;
import com.example.retail_loan_document_completeness_checker.dto.MarkStaleRequest;
import com.example.retail_loan_document_completeness_checker.dto.ReopenReviewRequest;
import com.example.retail_loan_document_completeness_checker.dto.StaleStatusResponse;
import com.example.retail_loan_document_completeness_checker.services.DossierStaleService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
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

@Validated
@RestController
@RequestMapping("/api/v1/dossiers")
public class DossierStaleController {

    private final DossierStaleService staleService;

    public DossierStaleController(DossierStaleService staleService) {
        this.staleService = staleService;
    }

    @PostMapping(value = "/{applicationId}/invalidate", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<StaleStatusResponse> invalidate(
            @PathVariable
            @Size(max = 50)
            @Pattern(regexp = "[A-Za-z0-9_-]+")
            String applicationId,
            @Valid @RequestBody MarkStaleRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.ok(staleService.markStale(applicationId, request, authentication));
    }

    @PostMapping(value = "/{applicationId}/reopen-review", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<StaleStatusResponse> reopenReview(
            @PathVariable
            @Size(max = 50)
            @Pattern(regexp = "[A-Za-z0-9_-]+")
            String applicationId,
            @Valid @RequestBody ReopenReviewRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.ok(staleService.reopenReview(applicationId, request, authentication));
    }

    @GetMapping("/{applicationId}/decision-history")
    public ResponseEntity<List<DecisionHistoryItem>> decisionHistory(
            @PathVariable
            @Size(max = 50)
            @Pattern(regexp = "[A-Za-z0-9_-]+")
            String applicationId,
            @RequestParam(name = "lenderId", required = false)
            String lenderId
    ) {
        return ResponseEntity.ok(staleService.getDecisionHistory(applicationId, lenderId));
    }
}

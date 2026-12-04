package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.dto.RequestSupplementRequest;
import com.example.retail_loan_document_completeness_checker.dto.RequestSupplementResponse;
import com.example.retail_loan_document_completeness_checker.dto.SupplementRequestHistoryItem;
import com.example.retail_loan_document_completeness_checker.services.DossierSupplementService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/dossiers")
public class DossierSupplementController {

    private final DossierSupplementService dossierSupplementService;

    public DossierSupplementController(DossierSupplementService dossierSupplementService) {
        this.dossierSupplementService = dossierSupplementService;
    }

    @PostMapping("/{applicationId}/request-supplement")
    public ResponseEntity<RequestSupplementResponse> requestSupplement(
            @PathVariable String applicationId,
            @Valid @RequestBody RequestSupplementRequest request,
            Authentication authentication) {
        RequestSupplementResponse response =
                dossierSupplementService.requestSupplement(applicationId, request, authentication);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{applicationId}/supplement-requests")
    public ResponseEntity<List<SupplementRequestHistoryItem>> getSupplementHistory(
            @PathVariable String applicationId) {
        return ResponseEntity.ok(dossierSupplementService.getSupplementHistory(applicationId));
    }
}
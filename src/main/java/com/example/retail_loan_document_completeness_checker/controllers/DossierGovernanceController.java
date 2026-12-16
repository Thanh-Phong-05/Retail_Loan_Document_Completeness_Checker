package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.CreateExceptionRequest;
import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.DecideExceptionRequest;
import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.DecisionHistoryDto;
import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.ExceptionRequestDto;
import com.example.retail_loan_document_completeness_checker.dto.SnapshotSealResponse;
import com.example.retail_loan_document_completeness_checker.dto.SnapshotVerifyResponse;
import com.example.retail_loan_document_completeness_checker.services.DossierSnapshotService;
import com.example.retail_loan_document_completeness_checker.services.ExceptionReviewService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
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

@Validated
@RestController
@RequestMapping("/api/v1/dossiers/{applicationId}")
public class DossierGovernanceController {

    private final DossierSnapshotService snapshotService;
    private final ExceptionReviewService exceptionReviewService;

    public DossierGovernanceController(
            DossierSnapshotService snapshotService,
            ExceptionReviewService exceptionReviewService
    ) {
        this.snapshotService = snapshotService;
        this.exceptionReviewService = exceptionReviewService;
    }

    @PostMapping("/snapshot")
    public ResponseEntity<SnapshotSealResponse> sealSnapshot(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @RequestParam(name = "version", required = false) Integer version,
            Authentication authentication
    ) {
        return ResponseEntity.ok(snapshotService.sealSnapshot(applicationId, version, authentication));
    }

    @GetMapping("/snapshot/verify")
    public ResponseEntity<SnapshotVerifyResponse> verifySnapshot(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @RequestParam(name = "version", required = false) Integer version,
            Authentication authentication
    ) {
        return ResponseEntity.ok(snapshotService.verifySnapshot(applicationId, version, authentication));
    }

    @PostMapping(value = "/exceptions", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ExceptionRequestDto> requestException(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @Valid @RequestBody CreateExceptionRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(exceptionReviewService.requestException(applicationId, request, authentication));
    }

    @PostMapping(value = "/exceptions/{exceptionId}/decision", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ExceptionRequestDto> decideException(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String exceptionId,
            @Valid @RequestBody DecideExceptionRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.ok(exceptionReviewService.decideException(applicationId, exceptionId, request, authentication));
    }

    @GetMapping("/exceptions")
    public ResponseEntity<List<ExceptionRequestDto>> getExceptions(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            Authentication authentication
    ) {
        return ResponseEntity.ok(exceptionReviewService.getExceptions(applicationId, authentication));
    }

    @GetMapping("/decision-history")
    public ResponseEntity<List<DecisionHistoryDto>> getDecisionHistory(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            Authentication authentication
    ) {
        return ResponseEntity.ok(exceptionReviewService.getDecisionHistory(applicationId, authentication));
    }
}
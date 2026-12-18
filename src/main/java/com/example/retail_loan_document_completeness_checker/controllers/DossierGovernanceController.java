package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.CreateExceptionRequest;
import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.DecideExceptionRequest;
import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.ExceptionRequestDto;
import com.example.retail_loan_document_completeness_checker.dto.FieldVerificationItemDto;
import com.example.retail_loan_document_completeness_checker.dto.SnapshotSealResponse;
import com.example.retail_loan_document_completeness_checker.dto.SnapshotVerifyResponse;
import com.example.retail_loan_document_completeness_checker.dto.UpsertAiFieldsRequest;
import com.example.retail_loan_document_completeness_checker.dto.VerifyFieldsRequest;
import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.services.DossierSnapshotService;
import com.example.retail_loan_document_completeness_checker.services.ExceptionReviewService;
import com.example.retail_loan_document_completeness_checker.services.FieldVerificationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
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
    private final ObjectProvider<FieldVerificationService> fieldVerificationServices;

    @Autowired
    public DossierGovernanceController(
            DossierSnapshotService snapshotService,
            ExceptionReviewService exceptionReviewService,
            ObjectProvider<FieldVerificationService> fieldVerificationServices
    ) {
        this.snapshotService = snapshotService;
        this.exceptionReviewService = exceptionReviewService;
        this.fieldVerificationServices = fieldVerificationServices;
    }

    public DossierGovernanceController(
            DossierSnapshotService snapshotService,
            ExceptionReviewService exceptionReviewService
    ) {
        this(snapshotService, exceptionReviewService, null);
    }

    @GetMapping("/fields")
    public ResponseEntity<List<FieldVerificationItemDto>> getFields(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @RequestParam(name = "version", required = false) @Positive Integer version,
            Authentication authentication
    ) {
        return ResponseEntity.ok(requireFieldService().getFields(applicationId, version, authentication));
    }

    @PostMapping(value = "/fields/ai", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<List<FieldVerificationItemDto>> upsertAiFields(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @Valid @RequestBody UpsertAiFieldsRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(requireFieldService().saveAiExtractedFields(applicationId, request, authentication));
    }

    @PatchMapping(value = "/fields/verify", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<List<FieldVerificationItemDto>> verifyFields(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @Valid @RequestBody VerifyFieldsRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.ok(requireFieldService().verifyFields(applicationId, request, authentication));
    }

    @PostMapping("/snapshot")
    public ResponseEntity<SnapshotSealResponse> sealSnapshot(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @RequestParam(name = "version", required = false) @Positive Integer version,
            @RequestParam(name = "expectedVersion", required = false) @Positive Integer expectedVersion,
            Authentication authentication
    ) {
        return ResponseEntity.ok(snapshotService.sealSnapshot(applicationId, version, expectedVersion, authentication));
    }

    @GetMapping("/snapshot/verify")
    public ResponseEntity<SnapshotVerifyResponse> verifySnapshot(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @RequestParam(name = "version", required = false) @Positive Integer version,
            @RequestParam(name = "expectedVersion", required = false) @Positive Integer expectedVersion,
            Authentication authentication
    ) {
        return ResponseEntity.ok(snapshotService.verifySnapshot(applicationId, version, expectedVersion, authentication));
    }

    @PostMapping(value = "/governance/exceptions", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ExceptionRequestDto> requestException(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @Valid @RequestBody CreateExceptionRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(exceptionReviewService.requestException(applicationId, request, authentication));
    }

    @PostMapping(value = "/governance/exceptions/{exceptionId}/decision", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ExceptionRequestDto> decideException(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String exceptionId,
            @Valid @RequestBody DecideExceptionRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.ok(exceptionReviewService.decideException(applicationId, exceptionId, request, authentication));
    }

    @GetMapping("/governance/exceptions")
    public ResponseEntity<?> getExceptions(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            Authentication authentication
    ) {
        return ResponseEntity.ok(exceptionReviewService.getExceptions(applicationId, authentication));
    }

    @GetMapping("/governance/decision-history")
    public ResponseEntity<?> getDecisionHistory(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            Authentication authentication
    ) {
        return ResponseEntity.ok(exceptionReviewService.getDecisionHistory(applicationId, authentication));
    }

    private FieldVerificationService requireFieldService() {
        FieldVerificationService service = fieldVerificationServices != null
                ? fieldVerificationServices.getIfAvailable()
                : null;
        if (service == null) {
            throw new ConfirmException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "FIELD_VERIFICATION_UNAVAILABLE",
                    "Field verification unavailable",
                    "Field verification service is currently unavailable"
            );
        }
        return service;
    }
}
package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.dto.DossierResponse;
import com.example.retail_loan_document_completeness_checker.dto.UploadDossierRequest;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.security.PiiMaskingUtil;
import com.example.retail_loan_document_completeness_checker.services.DossierService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Controlled JSON Manifest + file batch import (RFP DOC 01, DOC 02, ARC 01).
 */
@RestController
@RequestMapping("/api/v1/dossiers")
public class ManifestImportController {

    private final DossierService dossierService;
    private final ApplicationRepository applicationRepository;
    private final AuditLogRepository auditLogRepository;

    public ManifestImportController(
            DossierService dossierService,
            ApplicationRepository applicationRepository,
            AuditLogRepository auditLogRepository
    ) {
        this.dossierService = dossierService;
        this.applicationRepository = applicationRepository;
        this.auditLogRepository = auditLogRepository;
    }

    public record ManifestImportRequest(
            @NotBlank @Size(max = 50) String lenderId,
            @NotBlank @Size(max = 50) String applicationId,
            @NotBlank @Size(max = 100) String productType,
            @NotBlank @Size(max = 200) String applicantName,
            @NotBlank @Size(max = 30) String policyVersion,
            String exportTime,
            @Min(1) int expectedFileCount
    ) {}

    @PostMapping(value = "/import-manifest", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> importManifest(
            @Valid @RequestPart("manifest") ManifestImportRequest manifest,
            @RequestPart("files") List<MultipartFile> files,
            Authentication authentication
    ) {
        int actualCount = files == null ? 0 : files.size();
        if (actualCount != manifest.expectedFileCount()) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.BAD_REQUEST,
                    "Lô import không khớp manifest (RFP ARC 01): khai báo "
                            + manifest.expectedFileCount() + " tệp nhưng nhận được " + actualCount + " tệp."
            );
            problem.setTitle("Incomplete manifest batch");
            problem.setProperty("code", "INCOMPLETE_MANIFEST_BATCH");
            return ResponseEntity.badRequest().body(problem);
        }

        UploadDossierRequest uploadRequest = new UploadDossierRequest(
                manifest.applicationId(),
                manifest.productType(),
                manifest.applicantName()
        );
        DossierResponse dossier = dossierService.upload(uploadRequest, files);

        Application app = applicationRepository.findById(dossier.applicationId()).orElse(null);
        if (app != null) {
            String actor = authentication != null
                    ? PiiMaskingUtil.maskIdentifier(authentication.getName())
                    : "system";
            AuditLog log = new AuditLog();
            log.setAuditLogId(UUID.randomUUID().toString());
            log.setAction("MANIFEST_IMPORTED");
            log.setDetails("lenderId=" + manifest.lenderId()
                    + ";policyVersion=" + manifest.policyVersion()
                    + ";exportTime=" + (manifest.exportTime() != null ? manifest.exportTime() : Instant.now())
                    + ";fileCount=" + actualCount
                    + ";importedBy=" + actor);
            log.setCreatedAt(Instant.now());
            log.setApplication(app);
            auditLogRepository.save(log);
        }

        return ResponseEntity
                .created(URI.create("/api/v1/dossiers/" + dossier.applicationId()))
                .body(dossier);
    }
}

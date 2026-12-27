package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.dto.DossierResponse;
import com.example.retail_loan_document_completeness_checker.dto.UploadDossierRequest;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import com.example.retail_loan_document_completeness_checker.security.PersistedDossierFileScope;
import com.example.retail_loan_document_completeness_checker.security.PiiMaskingUtil;
import com.example.retail_loan_document_completeness_checker.services.DossierService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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

@RestController
@RequestMapping("/api/v1/dossiers")
public class ManifestImportController {

    private static final Logger log = LoggerFactory.getLogger(ManifestImportController.class);
    private static final int AUDIT_DETAILS_MAX_LENGTH = 1000;

    private final DossierService dossierService;
    private final ApplicationRepository applicationRepository;
    private final AuditLogRepository auditLogRepository;
    private final LenderContextResolver lenderContextResolver;

    @Autowired
    public ManifestImportController(
            DossierService dossierService,
            ApplicationRepository applicationRepository,
            AuditLogRepository auditLogRepository,
            LenderContextResolver lenderContextResolver
    ) {
        this.dossierService = dossierService;
        this.applicationRepository = applicationRepository;
        this.auditLogRepository = auditLogRepository;
        this.lenderContextResolver = lenderContextResolver != null ? lenderContextResolver : new LenderContextResolver();
    }

    public ManifestImportController(
            DossierService dossierService,
            ApplicationRepository applicationRepository,
            AuditLogRepository auditLogRepository
    ) {
        this(dossierService, applicationRepository, auditLogRepository, new LenderContextResolver());
    }

    public record ManifestImportRequest(
            @NotBlank @Size(max = 50) String lenderId,
            @NotBlank @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @NotBlank @Size(max = 100) String productType,
            @NotBlank @Size(max = 200) String applicantName,
            @NotBlank @Size(max = 30) String policyVersion,
            @Size(max = 64) String exportTime,
            @Min(1) int expectedFileCount
    ) {}

    @PostMapping(value = "/import-manifest", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> importManifest(
            @Valid @RequestPart("manifest") ManifestImportRequest manifest,
            @RequestPart("files") List<MultipartFile> files,
            Authentication authentication
    ) {
        if (!PersistedDossierFileScope.isIdentified(authentication)) {
            throw new DossierFileAccessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to import a manifest batch"
            );
        }
        boolean allowed = PersistedDossierFileScope.hasRole(authentication, "OFFICER")
                || PersistedDossierFileScope.hasRole(authentication, "REVIEWER");
        if (!allowed) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "STAFF_ROLE_REQUIRED",
                    "Only OFFICER or REVIEWER can import a manifest batch"
            );
        }

        String actorLender = lenderContextResolver.resolveLenderId(authentication);
        Application existing = applicationRepository.findById(manifest.applicationId()).orElse(null);

        if (!LenderContextResolver.sameLender(actorLender, manifest.lenderId())) {
            recordCrossLenderDenied(existing, manifest.applicationId(), authentication.getName(),
                    actorLender, manifest.lenderId(), "MANIFEST_LENDER_MISMATCH");
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "CROSS_LENDER_ACCESS_DENIED",
                    "Manifest lenderId does not match authenticated lender scope"
            );
        }

        if (existing != null) {
            try {
                lenderContextResolver.requireSameLender(authentication, existing.getLenderId());
            } catch (DossierFileAccessException ex) {
                recordCrossLenderDenied(existing, manifest.applicationId(), authentication.getName(),
                        actorLender, existing.getLenderId(), ex.code());
                throw ex;
            }
        }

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
        DossierResponse dossier = dossierService.upload(uploadRequest, files, manifest.policyVersion());

        Application app = applicationRepository.findById(dossier.applicationId()).orElse(null);
        if (app != null) {
            if (!LenderContextResolver.sameLender(app.getLenderId(), actorLender)) {
                app.setLenderId(actorLender);
                applicationRepository.save(app);
            }
            String actor = PiiMaskingUtil.maskIdentifier(authentication.getName());
            String safePolicy = PiiMaskingUtil.maskText(manifest.policyVersion());
            String safeExportTime = PiiMaskingUtil.maskText(
                    manifest.exportTime() != null ? manifest.exportTime() : Instant.now().toString());
            String details = "lenderId=" + PiiMaskingUtil.maskText(actorLender)
                    + ";policyVersion=" + safePolicy
                    + ";exportTime=" + safeExportTime
                    + ";fileCount=" + actualCount
                    + ";importedBy=" + actor;
            AuditLog auditLog = new AuditLog();
            auditLog.setAuditLogId(UUID.randomUUID().toString());
            auditLog.setAction("MANIFEST_IMPORTED");
            auditLog.setDetails(truncate(details, AUDIT_DETAILS_MAX_LENGTH));
            auditLog.setCreatedAt(Instant.now());
            auditLog.setApplication(app);
            auditLogRepository.save(auditLog);
        }

        return ResponseEntity
                .created(URI.create("/api/v1/dossiers/" + dossier.applicationId()))
                .body(dossier);
    }

    private void recordCrossLenderDenied(
            Application existing,
            String applicationId,
            String actorName,
            String actorLender,
            String targetLender,
            String reasonCode
    ) {
        String safeActor = PiiMaskingUtil.maskIdentifier(actorName);
        String safeAppId = PiiMaskingUtil.maskText(applicationId);
        String safeActorLender = PiiMaskingUtil.maskText(actorLender);
        String safeTargetLender = PiiMaskingUtil.maskText(targetLender);
        String details = "reason=" + reasonCode
                + ";applicationId=" + safeAppId
                + ";actor=" + safeActor
                + ";actorLender=" + safeActorLender
                + ";targetLender=" + safeTargetLender;
        log.warn("SECURITY_AUDIT CROSS_LENDER_ACCESS_DENIED {}", details);
        if (existing != null) {
            try {
                AuditLog audit = new AuditLog();
                audit.setAuditLogId(UUID.randomUUID().toString());
                audit.setAction("CROSS_LENDER_ACCESS_DENIED");
                audit.setDetails(truncate(details, AUDIT_DETAILS_MAX_LENGTH));
                audit.setCreatedAt(Instant.now());
                audit.setApplication(existing);
                auditLogRepository.save(audit);
            } catch (RuntimeException ex) {
                log.warn("Could not persist CROSS_LENDER_ACCESS_DENIED audit log for {}", safeAppId);
            }
        }
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}

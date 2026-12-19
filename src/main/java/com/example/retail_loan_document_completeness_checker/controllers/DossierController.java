package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.dto.ConfirmDossierRequest;
import com.example.retail_loan_document_completeness_checker.dto.DocumentContent;
import com.example.retail_loan_document_completeness_checker.dto.DossierResponse;
import com.example.retail_loan_document_completeness_checker.dto.ReviewDocumentRequest;
import com.example.retail_loan_document_completeness_checker.dto.UploadDossierRequest;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.exceptions.FileStorageException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.ConfirmOperation;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.security.DossierFileAuthorizationService;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import com.example.retail_loan_document_completeness_checker.security.PersistedDossierFileScope;
import com.example.retail_loan_document_completeness_checker.services.ConfirmService;
import com.example.retail_loan_document_completeness_checker.services.DossierService;
import com.example.retail_loan_document_completeness_checker.services.DurableConfirmCoordinator;
import com.example.retail_loan_document_completeness_checker.services.FieldVerificationService;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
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
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

@Validated
@RestController
@RequestMapping("/api/v1/dossiers")
public class DossierController {

    private final DossierService dossierService;
    private final Validator validator;
    private final ObjectProvider<ConfirmService> confirmServices;
    private final ObjectProvider<DurableConfirmCoordinator> durableConfirm;
    private final DossierFileAuthorizationService fileAuthorization;
    private final ObjectProvider<ApplicationRepository> applicationRepositories;
    private final ObjectProvider<LenderContextResolver> lenderContextResolvers;

    @Autowired
    public DossierController(DossierService dossierService, Validator validator,
                             ObjectProvider<ConfirmService> confirmServices,
                             ObjectProvider<DurableConfirmCoordinator> durableConfirm,
                             DossierFileAuthorizationService fileAuthorization,
                             ObjectProvider<FieldVerificationService> fieldVerificationServices,
                             ObjectProvider<ApplicationRepository> applicationRepositories,
                             ObjectProvider<LenderContextResolver> lenderContextResolvers) {
        this.dossierService = dossierService;
        this.validator = validator;
        this.confirmServices = confirmServices;
        this.durableConfirm = durableConfirm;
        this.fileAuthorization = fileAuthorization;
        this.applicationRepositories = applicationRepositories;
        this.lenderContextResolvers = lenderContextResolvers;
    }

    public DossierController(DossierService dossierService, Validator validator,
                             ObjectProvider<ConfirmService> confirmServices,
                             ObjectProvider<DurableConfirmCoordinator> durableConfirm,
                             DossierFileAuthorizationService fileAuthorization,
                             ObjectProvider<FieldVerificationService> fieldVerificationServices) {
        this(dossierService, validator, confirmServices, durableConfirm, fileAuthorization,
                fieldVerificationServices, null, null);
    }

    public DossierController(DossierService dossierService, Validator validator,
                             ObjectProvider<ConfirmService> confirmServices,
                             ObjectProvider<DurableConfirmCoordinator> durableConfirm,
                             DossierFileAuthorizationService fileAuthorization) {
        this(dossierService, validator, confirmServices, durableConfirm, fileAuthorization,
                null, null, null);
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<DossierResponse> upload(
            @Valid @RequestPart("metadata") UploadDossierRequest metadata,
            @RequestPart("files") List<MultipartFile> files,
            Authentication authentication
    ) {
        ApplicationRepository appRepo = applicationRepositories != null ? applicationRepositories.getIfAvailable() : null;
        LenderContextResolver resolver = lenderContextResolvers != null ? lenderContextResolvers.getIfAvailable() : null;
        String actorLender = null;
        if (authentication != null && PersistedDossierFileScope.isIdentified(authentication) && resolver != null) {
            actorLender = resolver.resolveLenderId(authentication);
            if (appRepo != null && metadata.applicationId() != null && !metadata.applicationId().isBlank()) {
                Application existing = appRepo.findById(metadata.applicationId()).orElse(null);
                if (existing != null) {
                    resolver.requireSameLender(authentication, existing.getLenderId());
                }
            }
        }

        DossierResponse dossier = dossierService.upload(metadata, files);
        if (appRepo != null && actorLender != null) {
            Application saved = appRepo.findById(dossier.applicationId()).orElse(null);
            if (saved != null) {
                boolean changed = false;
                if (!LenderContextResolver.sameLender(saved.getLenderId(), actorLender)) {
                    saved.setLenderId(actorLender);
                    changed = true;
                }
                if (PersistedDossierFileScope.hasRole(authentication, "CUSTOMER")
                        && (saved.getOwnerSubject() == null || saved.getOwnerSubject().isBlank())) {
                    saved.setOwnerSubject(authentication.getName());
                    changed = true;
                }
                if (changed) {
                    appRepo.save(saved);
                }
            }
        }

        return ResponseEntity
                .created(URI.create("/api/v1/dossiers/" + dossier.applicationId()))
                .body(dossier);
    }

    public ResponseEntity<DossierResponse> upload(
            UploadDossierRequest metadata,
            List<MultipartFile> files
    ) {
        DossierResponse dossier = dossierService.upload(metadata, files);
        return ResponseEntity
                .created(URI.create("/api/v1/dossiers/" + dossier.applicationId()))
                .body(dossier);
    }

    @PostMapping(value = "/{applicationId}/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> confirm(
            @PathVariable String applicationId,
            @RequestBody ConfirmDossierRequest request,
            Authentication authentication
    ) {
        if (request == null || !applicationId.matches("[A-Za-z0-9_-]{1,50}") || !validator.validate(request).isEmpty()) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.BAD_REQUEST, "The confirmation request is invalid");
            problem.setTitle("Invalid confirmation request");
            problem.setProperty("code", "INVALID_CONFIRM_REQUEST");
            return ResponseEntity.badRequest().body(problem);
        }

        DurableConfirmCoordinator coordinator = durableConfirm.getIfAvailable();
        if (coordinator != null) {
            var result = coordinator.confirm(applicationId, request, authentication);
            return result.state() == ConfirmOperation.State.COMPLETED
                    ? ResponseEntity.ok(result)
                    : ResponseEntity.accepted().location(URI.create(result.statusUrl())).body(result);
        }
        ConfirmService service = confirmServices.getIfAvailable();
        if (service == null) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.SERVICE_UNAVAILABLE, "Dossier confirmation is currently unavailable");
            problem.setTitle("Dossier confirmation unavailable");
            problem.setProperty("code", "DOSSIER_CONFIRMATION_UNAVAILABLE");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(problem);
        }
        return ResponseEntity.ok(service.confirm(applicationId, request, authentication));
    }

    @GetMapping("/{applicationId}/confirm-operations/{operationId}")
    public ResponseEntity<?> confirmStatus(@PathVariable String applicationId,
                                           @PathVariable String operationId,
                                           Authentication authentication) {
        if (!applicationId.matches("[A-Za-z0-9_-]{1,50}")
                || !operationId.matches("[0-9a-fA-F-]{36}")) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.BAD_REQUEST, "Invalid applicationId or operationId format");
            problem.setTitle("Invalid confirmation status request");
            problem.setProperty("code", "INVALID_CONFIRM_OPERATION_REQUEST");
            return ResponseEntity.badRequest().body(problem);
        }
        DurableConfirmCoordinator coordinator = durableConfirm.getIfAvailable();
        if (coordinator == null) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                    HttpStatus.SERVICE_UNAVAILABLE, "Durable confirmation status is currently unavailable");
            problem.setTitle("Dossier confirmation unavailable");
            problem.setProperty("code", "DOSSIER_CONFIRMATION_UNAVAILABLE");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(problem);
        }
        return ResponseEntity.ok(coordinator.status(applicationId, operationId, authentication));
    }

    @GetMapping
    public List<DossierResponse> getAllDossiers(
            @RequestParam(name = "applicantName", required = false) String applicantName,
            Authentication authentication
    ) {
        if (!PersistedDossierFileScope.isIdentified(authentication)) {
            throw new DossierFileAccessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to list dossiers"
            );
        }
        List<DossierResponse> raw = (applicantName == null || applicantName.isBlank())
                ? dossierService.getAllDossiers()
                : dossierService.getAllDossiers(applicantName);

        ApplicationRepository appRepo = applicationRepositories != null ? applicationRepositories.getIfAvailable() : null;
        LenderContextResolver resolver = lenderContextResolvers != null ? lenderContextResolvers.getIfAvailable() : null;
        if (appRepo == null || resolver == null) {
            return raw;
        }
        String actorLender = resolver.resolveLenderId(authentication);
        boolean isStaff = PersistedDossierFileScope.hasRole(authentication, "OFFICER")
                || PersistedDossierFileScope.hasRole(authentication, "REVIEWER")
                || PersistedDossierFileScope.hasRole(authentication, "CHECKER");

        return raw.stream()
                .filter(item -> {
                    Application app = appRepo.findById(item.applicationId()).orElse(null);
                    if (app == null || !LenderContextResolver.sameLender(actorLender, app.getLenderId())) {
                        return false;
                    }
                    if (isStaff) {
                        return true;
                    }
                    return app.getOwnerSubject() != null
                            && app.getOwnerSubject().equals(authentication.getName());
                })
                .toList();
    }

    public List<DossierResponse> getAllDossiers(String applicantName) {
        if (applicantName == null || applicantName.isBlank()) {
            return dossierService.getAllDossiers();
        }
        return dossierService.getAllDossiers(applicantName);
    }

    public List<DossierResponse> getAllDossiers() {
        return dossierService.getAllDossiers();
    }

    @GetMapping("/{applicationId}")
    public DossierResponse getLatest(
            @PathVariable
            @Size(max = 50)
            @Pattern(regexp = "[A-Za-z0-9_-]+")
            String applicationId,
            Authentication authentication
    ) {
        if (fileAuthorization != null) {
            fileAuthorization.requireRead(authentication, applicationId);
        }
        return dossierService.getLatest(applicationId);
    }

    public DossierResponse getLatest(String applicationId) {
        return dossierService.getLatest(applicationId);
    }

    @GetMapping({"/{applicationId}/files/{fileId}", "/{applicationId}/files/{fileId}/content"})
    public ResponseEntity<Resource> getFileContent(
            @PathVariable
            @Size(max = 50)
            @Pattern(regexp = "[A-Za-z0-9_-]+")
            String applicationId,
            @PathVariable
            @Size(max = 50)
            @Pattern(regexp = "[A-Za-z0-9_-]+")
            String fileId,
            Authentication authentication
    ) {
        fileAuthorization.requireRead(authentication, applicationId);
        DocumentContent content = dossierService.getFileContent(applicationId, fileId);
        MediaType mediaType = switch (content.contentType()) {
            case MediaType.APPLICATION_PDF_VALUE -> MediaType.APPLICATION_PDF;
            case MediaType.IMAGE_PNG_VALUE -> MediaType.IMAGE_PNG;
            case MediaType.IMAGE_JPEG_VALUE -> MediaType.IMAGE_JPEG;
            default -> throw new FileStorageException("Unsupported stored document type", null);
        };
        ContentDisposition contentDisposition = ContentDisposition.inline()
                .filename(content.fileName(), StandardCharsets.UTF_8)
                .build();

        return ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.CONTENT_DISPOSITION, contentDisposition.toString())
                .body(content.resource());
    }

    @PatchMapping(value = "/{applicationId}/files/{fileId}/review", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<DossierResponse> reviewDocument(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String fileId,
            @Valid @RequestBody ReviewDocumentRequest request,
            Authentication authentication
    ) {
        boolean staff = PersistedDossierFileScope.isIdentified(authentication)
                && (PersistedDossierFileScope.hasRole(authentication, "OFFICER")
                || PersistedDossierFileScope.hasRole(authentication, "REVIEWER"));
        if (!staff) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "DOCUMENT_REVIEW_DENIED",
                    "Only OFFICER or REVIEWER can review documents"
            );
        }
        if (applicationRepositories != null && lenderContextResolvers != null) {
            ApplicationRepository appRepo = applicationRepositories.getIfAvailable();
            LenderContextResolver resolver = lenderContextResolvers.getIfAvailable();
            if (appRepo != null && resolver != null) {
                Application app = appRepo.findById(applicationId).orElse(null);
                if (app != null) {
                    resolver.requireSameLender(authentication, app.getLenderId());
                }
            }
        }
        DossierResponse updated = dossierService.reviewDocument(
                applicationId, fileId, request, authentication.getName());
        return ResponseEntity.ok(updated);
    }

    @GetMapping(value = "/{applicationId}/export", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> exportEvidencePackage(
            @PathVariable @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9_-]+") String applicationId,
            Authentication authentication
    ) {
        fileAuthorization.requireRead(authentication, applicationId);
        String exportedBy = PersistedDossierFileScope.isIdentified(authentication)
                ? authentication.getName()
                : "anonymous";
        var evidencePackage = dossierService.exportEvidencePackage(applicationId, exportedBy);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename("Evidence_" + applicationId + ".json", StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(evidencePackage);
    }
}
package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.DocumentResponse;
import com.example.retail_loan_document_completeness_checker.dto.DossierResponse;
import com.example.retail_loan_document_completeness_checker.dto.UploadDossierRequest;
import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import com.example.retail_loan_document_completeness_checker.security.PersistedDossierFileScope;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.models.CompletenessResult;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.ConfirmOperation;
import com.example.retail_loan_document_completeness_checker.models.DocStatus;
import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.models.WorkflowCorrelation;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ConfirmOperationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DocumentFileRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.WorkflowCorrelationRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class DossierPersistenceService {

    private final ApplicationRepository applicationRepository;
    private final DossierVersionRepository dossierVersionRepository;
    private final AuditLogRepository auditLogRepository;
    private final DocumentFileRepository documentFileRepository;
    private final ConfirmOperationRepository confirmOperations;
    private final WorkflowCorrelationRepository workflowCorrelations;
    private final LenderContextResolver lenderContextResolver;

    @Value("${app.camunda.enabled:false}")
    private boolean camundaEnabled;
    @Value("${app.camunda.process-id:retail-loan-document-completeness}")
    private String camundaProcessId;
    @Value("${app.camunda.confirm-element-id:Activity_0462f5z}")
    private String confirmElementId;

    @Autowired
    public DossierPersistenceService(
            ApplicationRepository applicationRepository,
            DossierVersionRepository dossierVersionRepository,
            AuditLogRepository auditLogRepository,
            DocumentFileRepository documentFileRepository,
            ConfirmOperationRepository confirmOperations,
            WorkflowCorrelationRepository workflowCorrelations,
            LenderContextResolver lenderContextResolver
    ) {
        this.applicationRepository = applicationRepository;
        this.dossierVersionRepository = dossierVersionRepository;
        this.auditLogRepository = auditLogRepository;
        this.documentFileRepository = documentFileRepository;
        this.confirmOperations = confirmOperations;
        this.workflowCorrelations = workflowCorrelations;
        this.lenderContextResolver = lenderContextResolver != null ? lenderContextResolver : new LenderContextResolver();
    }

    public DossierPersistenceService(
            ApplicationRepository applicationRepository,
            DossierVersionRepository dossierVersionRepository,
            AuditLogRepository auditLogRepository,
            DocumentFileRepository documentFileRepository,
            ConfirmOperationRepository confirmOperations,
            WorkflowCorrelationRepository workflowCorrelations
    ) {
        this(applicationRepository, dossierVersionRepository, auditLogRepository,
                documentFileRepository, confirmOperations, workflowCorrelations, new LenderContextResolver());
    }

    public DossierPersistenceService(ApplicationRepository applicationRepository,
                                     DossierVersionRepository dossierVersionRepository,
                                     AuditLogRepository auditLogRepository,
                                     DocumentFileRepository documentFileRepository) {
        this(applicationRepository, dossierVersionRepository, auditLogRepository,
                documentFileRepository, null, null, new LenderContextResolver());
    }

    public DossierPersistenceService(
            ApplicationRepository applicationRepository,
            DossierVersionRepository dossierVersionRepository,
            AuditLogRepository auditLogRepository
    ) {
        this(applicationRepository, dossierVersionRepository, auditLogRepository, null);
    }

    @Transactional
    public DossierResponse saveUpload(UploadDossierRequest request, List<StoredFile> storedFiles) {
        String currentLenderId = lenderContextResolver.resolveCurrentLenderId();
        Optional<Application> existing = applicationRepository.findByIdForUpdate(request.applicationId());
        Application application = existing.orElseGet(() -> newApplication(request, currentLenderId));
        if (existing.isPresent()) {
            lenderContextResolver.requireSameLender(application.getLenderId());
        }
        bindUploadOwner(application, existing.isEmpty());
        if (confirmOperations != null && confirmOperations.existsByApplicationIdAndStateIn(
                request.applicationId(), List.of(ConfirmOperation.State.PENDING,
                        ConfirmOperation.State.COMPLETING, ConfirmOperation.State.RECONCILING,
                        ConfirmOperation.State.REQUIRES_INTERVENTION))) {
            throw new ConfirmException(HttpStatus.CONFLICT, "CONFIRM_IN_PROGRESS",
                    "Confirmation in progress", "Upload is blocked while workflow confirmation is unresolved");
        }
        application.setProductType(request.productType());
        application.setApplicantName(request.applicantName());
        application.setSubmissionDate(LocalDate.now());
        application.setCompletenessStatus(CompletenessStatus.INCOMPLETE);
        application.setAiAutoApproveBlocked(Boolean.TRUE);

        int nextVersion = dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(request.applicationId())
                .map(version -> version.getVersionNumber() + 1)
                .orElse(1);

        DossierVersion dossierVersion = new DossierVersion();
        dossierVersion.setDossierVersionId(UUID.randomUUID().toString());
        dossierVersion.setVersionNumber(nextVersion);
        dossierVersion.setCreatedAt(Instant.now());
        storedFiles.stream().map(this::toDocument).forEach(dossierVersion::addDocument);
        application.addDossierVersion(dossierVersion);

        applicationRepository.save(application);
        auditLogRepository.save(uploadAuditLog(application, dossierVersion));
        if (camundaEnabled) {
            WorkflowCorrelation intent = new WorkflowCorrelation();
            intent.setId(UUID.randomUUID().toString());
            intent.setApplicationId(request.applicationId());
            intent.setDossierVersion(nextVersion);
            intent.setProcessId(camundaProcessId);
            intent.setConfirmElementId(confirmElementId);
            intent.setTenantId("<default>");
            intent.setCreatedAt(Instant.now());
            intent.setState(WorkflowCorrelation.State.START_PENDING);
            workflowCorrelations.saveAndFlush(intent);
        }
        return toResponse(application, dossierVersion);
    }

    @Transactional(readOnly = true)
    public DossierResponse getLatest(String applicationId) {
        Application application = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(application.getLenderId());
        DossierVersion version = dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        return toResponse(application, version);
    }

    @Transactional(readOnly = true)
    public List<DossierResponse> getAllLatest() {
        return getAllLatest(null);
    }

    @Transactional(readOnly = true)
    public List<DossierResponse> getAllLatest(String applicantName) {
        String currentLenderId = lenderContextResolver.resolveCurrentLenderId();
        List<Application> applications = (applicantName == null || applicantName.isBlank())
                ? applicationRepository.findAll()
                : applicationRepository.findByApplicantNameContainingIgnoreCase(applicantName.trim());

        return applications.stream()
                .filter(application -> currentLenderId.equalsIgnoreCase(
                        LenderContextResolver.normalizeLenderId(application.getLenderId())))
                .map(application -> dossierVersionRepository
                        .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(application.getApplicationId())
                        .map(version -> toResponse(application, version)))
                .flatMap(Optional::stream)
                .sorted(Comparator.comparing(DossierResponse::versionCreatedAt).reversed())
                .toList();
    }

    @Transactional(readOnly = true)
    public DocumentFile getDocumentFile(String applicationId, String fileId) {
        if (documentFileRepository == null) {
            throw new DossierNotFoundException(applicationId);
        }
        DocumentFile file = documentFileRepository
                .findByFileIdAndDossierVersionApplicationApplicationId(fileId, applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        if (file.getDossierVersion() != null && file.getDossierVersion().getApplication() != null) {
            lenderContextResolver.requireSameLender(file.getDossierVersion().getApplication().getLenderId());
        }
        return file;
    }

    private Application newApplication(UploadDossierRequest request, String lenderId) {
        Application application = new Application();
        application.setApplicationId(request.applicationId());
        application.setLenderId(lenderId);
        application.setAiAutoApproveBlocked(Boolean.TRUE);
        return application;
    }

    private void bindUploadOwner(Application application, boolean isNew) {
        Authentication actor = SecurityContextHolder.getContext().getAuthentication();
        boolean customer = PersistedDossierFileScope.isIdentified(actor)
                && PersistedDossierFileScope.hasRole(actor, "CUSTOMER");
        String subject = customer ? actor.getName() : null;
        if (subject != null && subject.length() > 200) {
            throw new DossierFileAccessException(HttpStatus.FORBIDDEN, "FILE_ACCESS_DENIED");
        }
        if (isNew) {
            application.setOwnerSubject(subject);
        } else if ((application.getOwnerSubject() != null || customer)
                && (subject == null || !subject.equals(application.getOwnerSubject()))) {
            throw new DossierFileAccessException(HttpStatus.FORBIDDEN, "FILE_ACCESS_DENIED");
        }
    }

    private DocumentFile toDocument(StoredFile storedFile) {
        DocumentFile document = new DocumentFile();
        document.setFileId(storedFile.fileId());
        document.setDocType(DocType.UNKNOWN);
        document.setFileName(storedFile.originalFileName());
        document.setStoredFileName(storedFile.storedFileName());
        document.setStoragePath(storedFile.storagePath().toString());
        document.setContentType(storedFile.contentType());
        document.setFileSize(storedFile.fileSize());
        document.setFileHashSha256(storedFile.sha256());
        document.setStatus(DocStatus.PENDING);
        return document;
    }

    private AuditLog uploadAuditLog(Application application, DossierVersion version) {
        AuditLog auditLog = new AuditLog();
        auditLog.setAuditLogId(UUID.randomUUID().toString());
        auditLog.setAction("DOSSIER_UPLOADED");
        auditLog.setDetails("Created dossier version " + version.getVersionNumber()
                + " with " + version.getDocuments().size() + " document(s) [lender=" + application.getLenderId() + "]");
        auditLog.setCreatedAt(Instant.now());
        auditLog.setApplication(application);
        return auditLog;
    }

    private DossierResponse toResponse(Application application, DossierVersion version) {
        List<DocumentResponse> documents = version.getDocuments().stream()
                .map(document -> new DocumentResponse(
                        document.getFileId(),
                        document.getDocType(),
                        document.getFileName(),
                        document.getContentType(),
                        document.getFileSize(),
                        document.getFileHashSha256(),
                        document.getStatus(),
                        resolveReason(document),
                        document.getMissingPeriod(),
                        document.getPageCount(),
                        document.getPageAnchor()
                ))
                .toList();

        return new DossierResponse(
                application.getApplicationId(),
                application.getProductType(),
                application.getApplicantName(),
                application.getSubmissionDate(),
                version.getVersionNumber(),
                version.getCreatedAt(),
                application.getCompletenessStatus(),
                documents,
                application.getLenderId()
        );
    }

    private String resolveReason(DocumentFile document) {
        if (document.getCompletenessResults() == null || document.getCompletenessResults().isEmpty()) {
            return null;
        }
        List<String> reasons = document.getCompletenessResults().stream()
                .map(CompletenessResult::getReason)
                .filter(reason -> reason != null && !reason.isBlank())
                .distinct()
                .toList();
        return reasons.isEmpty() ? null : String.join("; ", reasons);
    }
}
package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.DecisionHistoryItem;
import com.example.retail_loan_document_completeness_checker.dto.DocumentResponse;
import com.example.retail_loan_document_completeness_checker.dto.DossierResponse;
import com.example.retail_loan_document_completeness_checker.dto.ReviewDocumentRequest;
import com.example.retail_loan_document_completeness_checker.dto.UploadDossierRequest;
import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.models.CompletenessResult;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.ConfirmOperation;
import com.example.retail_loan_document_completeness_checker.models.DecisionHistory;
import com.example.retail_loan_document_completeness_checker.models.DecisionType;
import com.example.retail_loan_document_completeness_checker.models.DocStatus;
import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.models.StaleReasonCode;
import com.example.retail_loan_document_completeness_checker.models.WorkflowCorrelation;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ConfirmOperationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DecisionHistoryRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DocumentFileRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.WorkflowCorrelationRepository;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import com.example.retail_loan_document_completeness_checker.security.PersistedDossierFileScope;
import com.example.retail_loan_document_completeness_checker.security.PiiMaskingUtil;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class DossierPersistenceService {

    private static final int AUDIT_DETAILS_MAX_LENGTH = 1000;

    private final ApplicationRepository applicationRepository;
    private final DossierVersionRepository dossierVersionRepository;
    private final AuditLogRepository auditLogRepository;
    private final DocumentFileRepository documentFileRepository;
    private final ConfirmOperationRepository confirmOperations;
    private final WorkflowCorrelationRepository workflowCorrelations;
    private final LenderContextResolver lenderContextResolver;
    private final DecisionHistoryRepository decisionHistoryRepository;
    private final ObjectProvider<DossierStaleService> dossierStaleServiceProvider;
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
            ObjectProvider<LenderContextResolver> lenderContextResolverProvider,
            ObjectProvider<DecisionHistoryRepository> decisionHistoryProvider,
            ObjectProvider<DossierStaleService> dossierStaleServiceProvider
    ) {
        this.applicationRepository = applicationRepository;
        this.dossierVersionRepository = dossierVersionRepository;
        this.auditLogRepository = auditLogRepository;
        this.documentFileRepository = documentFileRepository;
        this.confirmOperations = confirmOperations;
        this.workflowCorrelations = workflowCorrelations;
        this.lenderContextResolver = lenderContextResolverProvider != null
                ? lenderContextResolverProvider.getIfAvailable(LenderContextResolver::new)
                : new LenderContextResolver();
        this.decisionHistoryRepository = decisionHistoryProvider != null ? decisionHistoryProvider.getIfAvailable() : null;
        this.dossierStaleServiceProvider = dossierStaleServiceProvider;
    }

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
        this.decisionHistoryRepository = null;
        this.dossierStaleServiceProvider = null;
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
        boolean wasReady = existing.isPresent()
                && application.getCompletenessStatus() == CompletenessStatus.READY_FOR_CREDIT_REVIEW;
        Instant now = Instant.now();

        application.setProductType(request.productType());
        application.setApplicantName(request.applicantName());
        application.setSubmissionDate(LocalDate.now());
        application.setAiAutoApproveBlocked(Boolean.TRUE);

        int nextVersion = dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(request.applicationId())
                .map(version -> version.getVersionNumber() + 1)
                .orElse(1);

        List<String> inferredAffectedDocs = List.of();
        String staleDetail = null;
        if (wasReady) {
            inferredAffectedDocs = inferAffectedDocumentTypes(storedFiles);
            staleDetail = "Hồ sơ có chứng từ thay thế/bổ sung mới ở phiên bản v" + nextVersion
                    + " sau khi đã chốt READY_FOR_CREDIT_REVIEW.";
            application.setCompletenessStatus(CompletenessStatus.STALE);
            application.setStaleReasonCode(StaleReasonCode.FILE_ADDED_OR_REPLACED);
            application.setStaleReasonDetail(staleDetail);
            application.setStaleAt(now);
            application.setAffectedDocumentTypes(DossierStaleService.joinDocumentTypes(inferredAffectedDocs));
            application.setReopenRequiredConfirmation(true);
        } else {
            application.setCompletenessStatus(CompletenessStatus.INCOMPLETE);
        }

        DossierVersion dossierVersion = new DossierVersion();
        dossierVersion.setDossierVersionId(UUID.randomUUID().toString());
        dossierVersion.setVersionNumber(nextVersion);
        dossierVersion.setCreatedAt(now);
        storedFiles.stream().map(this::toDocument).forEach(dossierVersion::addDocument);
        application.addDossierVersion(dossierVersion);

        applicationRepository.save(application);
        auditLogRepository.save(uploadAuditLog(application, dossierVersion));
        if (wasReady) {
            recordAutoStaleOnUpload(application, nextVersion, inferredAffectedDocs, staleDetail, now);
        }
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

    @Transactional
    public DossierResponse reviewDocument(
            String applicationId,
            String fileId,
            ReviewDocumentRequest request,
            String actorId
    ) {
        Application application = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(application.getLenderId());
        DossierVersion latestVersion = dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        DocumentFile document = latestVersion.getDocuments().stream()
                .filter(candidate -> fileId.equals(candidate.getFileId()))
                .findFirst()
                .orElseThrow(() -> new DossierNotFoundException(applicationId));

        String normalizedDecision = null;
        if (request.decision() != null && !request.decision().isBlank()) {
            String upper = request.decision().trim().toUpperCase();
            if ("ACCEPTED".equals(upper) || "REJECTED".equals(upper)) {
                normalizedDecision = upper;
            } else {
                throw new IllegalArgumentException("Decision must be ACCEPTED or REJECTED");
            }
        }

        document.setReviewerDecision(normalizedDecision);
        if (request.overrideDocType() != null) {
            document.setReviewerOverrideDocType(request.overrideDocType());
        }
        if (request.note() != null) {
            String cleanNote = request.note().trim();
            document.setReviewerNote(cleanNote.isEmpty() ? null : cleanNote);
        }
        document.setReviewedBy(actorId);
        document.setReviewedAt(Instant.now());

        if (application.getCompletenessStatus() != CompletenessStatus.READY_FOR_CREDIT_REVIEW
                && application.getCompletenessStatus() != CompletenessStatus.STALE) {
            application.setCompletenessStatus(evaluateEffectivePreReviewStatus(latestVersion.getDocuments()));
        }

        AuditLog audit = new AuditLog();
        audit.setAuditLogId(UUID.randomUUID().toString());
        audit.setAction("DOCUMENT_REVIEWED");
        audit.setDetails(truncate(String.format(
                "file=%s;aiType=%s;overrideType=%s;aiStatus=%s;decision=%s;actor=%s;note=%s",
                document.getFileName(),
                document.getDocType(),
                document.getReviewerOverrideDocType(),
                document.getStatus(),
                document.getReviewerDecision(),
                actorId,
                document.getReviewerNote() != null ? document.getReviewerNote() : ""
        ), AUDIT_DETAILS_MAX_LENGTH));
        audit.setCreatedAt(Instant.now());
        audit.setApplication(application);
        auditLogRepository.save(audit);
        applicationRepository.save(application);

        return toResponse(application, latestVersion);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> exportEvidencePackage(String applicationId, String exportedBy) {
        Application application = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(application.getLenderId());
        DossierVersion version = dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));

        boolean stale = isReadinessStale(application);
        Map<String, Object> exportMeta = new LinkedHashMap<>();
        exportMeta.put("exportId", UUID.randomUUID().toString());
        exportMeta.put("exportedAt", Instant.now().toString());
        exportMeta.put("exportedBy", PiiMaskingUtil.maskIdentifier(exportedBy));
        exportMeta.put("mode", "FROZEN_SNAPSHOT");
        exportMeta.put("policyVersion", "1.0");
        exportMeta.put("disclaimer", "Bản xuất xác nhận tính đầy đủ hồ sơ tại thời điểm chụp dữ liệu; không xác thực giấy tờ thật/giả, không phải quyết định phê duyệt tín dụng hay giải ngân.");

        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("applicationId", application.getApplicationId());
        scope.put("lenderId", application.getLenderId());
        scope.put("productType", application.getProductType());
        scope.put("applicantName", application.getApplicantName());
        scope.put("dossierVersion", version.getVersionNumber());
        scope.put("manifestHash", "db-manifest-" + version.getDossierVersionId());
        scope.put("submissionDate", application.getSubmissionDate() != null ? application.getSubmissionDate().toString() : null);
        scope.put("versionCreatedAt", version.getCreatedAt() != null ? version.getCreatedAt().toString() : null);
        scope.put("completenessStatus", application.getCompletenessStatus() != null ? application.getCompletenessStatus().name() : null);
        scope.put("readinessStale", stale);

        var docs = version.getDocuments().stream()
                .sorted(Comparator.comparing(DocumentFile::getFileId, Comparator.nullsLast(String::compareTo)))
                .map(doc -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("fileId", doc.getFileId());
                    item.put("fileName", doc.getFileName());
                    item.put("contentType", doc.getContentType());
                    item.put("fileSize", doc.getFileSize());
                    item.put("fileHashSha256", doc.getFileHashSha256());
                    item.put("pageCount", doc.getPageCount());
                    item.put("machineDocType", doc.getDocType() != null ? doc.getDocType().name() : null);
                    item.put("machineStatus", doc.getStatus() != null ? doc.getStatus().name() : null);
                    item.put("effectiveDocType", (doc.getReviewerOverrideDocType() != null ? doc.getReviewerOverrideDocType() : doc.getDocType()).name());
                    item.put("pageAnchor", doc.getPageAnchor());
                    item.put("reason", resolveReason(doc));
                    item.put("missingPeriod", doc.getMissingPeriod());
                    item.put("reviewerDecision", doc.getReviewerDecision());
                    item.put("reviewerOverrideDocType", doc.getReviewerOverrideDocType() != null ? doc.getReviewerOverrideDocType().name() : null);
                    item.put("reviewerNote", doc.getReviewerNote());
                    item.put("reviewedBy", doc.getReviewedBy());
                    item.put("reviewedAt", doc.getReviewedAt() != null ? doc.getReviewedAt().toString() : null);
                    return item;
                })
                .toList();

        var confirmations = new ArrayList<>();
        if (confirmOperations != null) {
            for (var op : confirmOperations.findByApplicationIdOrderByCreatedAtDesc(applicationId)) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("operationId", op.getId());
                item.put("dossierVersion", op.getDossierVersion());
                item.put("state", op.getState().name());
                item.put("reviewerName", op.getReviewerName());
                item.put("actorId", op.getActorId());
                item.put("actorRole", op.getActorRole());
                item.put("note", op.getNote());
                item.put("evidenceValidUntil", op.getEvidenceValidUntil() != null ? op.getEvidenceValidUntil().toString() : null);
                item.put("auditLogId", op.getAuditLogId());
                item.put("confirmedAt", op.getUpdatedAt() != null ? op.getUpdatedAt().toString() : null);
                confirmations.add(item);
            }
        }

        var auditTrail = auditLogRepository
                .findByApplicationApplicationIdOrderByCreatedAtAsc(applicationId).stream()
                .map(log -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("auditLogId", log.getAuditLogId());
                    item.put("action", log.getAction());
                    item.put("details", PiiMaskingUtil.maskText(log.getDetails()));
                    item.put("createdAt", log.getCreatedAt() != null ? log.getCreatedAt().toString() : null);
                    return item;
                })
                .toList();

        Map<String, Object> pkg = new LinkedHashMap<>();
        pkg.put("exportMetadata", exportMeta);
        pkg.put("scope", scope);
        pkg.put("documents", docs);
        pkg.put("confirmations", confirmations);
        pkg.put("auditTrail", auditTrail);
        return pkg;
    }

    private CompletenessStatus evaluateEffectivePreReviewStatus(List<DocumentFile> documents) {
        Map<DocType, Boolean> validByType = new LinkedHashMap<>();
        Map<DocType, DocStatus> statusByType = new LinkedHashMap<>();
        for (DocumentFile doc : documents) {
            DocType effectiveType = doc.getReviewerOverrideDocType() != null
                    ? doc.getReviewerOverrideDocType()
                    : doc.getDocType();
            if (effectiveType == null || effectiveType == DocType.UNKNOWN) continue;
            boolean accepted = "ACCEPTED".equalsIgnoreCase(doc.getReviewerDecision());
            boolean rejected = "REJECTED".equalsIgnoreCase(doc.getReviewerDecision());
            boolean isValid = !rejected && (accepted || doc.getStatus() == DocStatus.VALID);
            validByType.merge(effectiveType, isValid, (a, b) -> a || b);
            statusByType.putIfAbsent(effectiveType, doc.getStatus());
            if (isValid) {
                statusByType.put(effectiveType, DocStatus.VALID);
            }
        }
        for (DocType req : Set.of(DocType.NATIONAL_ID, DocType.LABOR_CONTRACT, DocType.BANK_STATEMENT, DocType.LOAN_APPLICATION)) {
            if (!statusByType.containsKey(req)) {
                return CompletenessStatus.INCOMPLETE;
            }
            if (!Boolean.TRUE.equals(validByType.get(req))) {
                DocStatus st = statusByType.get(req);
                if (req == DocType.NATIONAL_ID && st == DocStatus.MISSING_BACK_SIDE) {
                    return CompletenessStatus.INCOMPLETE;
                }
                if (req == DocType.BANK_STATEMENT && st == DocStatus.PERIOD_GAP) {
                    return CompletenessStatus.INCOMPLETE;
                }
            }
        }
        return CompletenessStatus.REVIEW_NEEDED;
    }

    boolean isReadinessStale(Application application) {
        if (confirmOperations == null) return false;
        if (application.getCompletenessStatus() == CompletenessStatus.READY_FOR_CREDIT_REVIEW) {
            return false;
        }
        return confirmOperations.existsByApplicationIdAndStateIn(
                application.getApplicationId(),
                List.of(ConfirmOperation.State.COMPLETED)
        );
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
        auditLog.setDetails(truncate("Created dossier version " + version.getVersionNumber()
                        + " with " + version.getDocuments().size() + " document(s) [lender=" + application.getLenderId() + "]",
                AUDIT_DETAILS_MAX_LENGTH));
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
                        document.getPageAnchor(),
                        document.getReviewerDecision(),
                        document.getReviewerOverrideDocType(),
                        document.getReviewerNote(),
                        document.getReviewedBy(),
                        document.getReviewedAt()
                ))
                .toList();

        List<DecisionHistoryItem> history = decisionHistoryRepository == null
                ? List.of()
                : decisionHistoryRepository.findByApplicationApplicationIdOrderByDecidedAtDesc(application.getApplicationId())
                .stream()
                .map(DossierStaleService::toHistoryItem)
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
                application.getLenderId(),
                application.getCompletenessStatus() == CompletenessStatus.STALE || isReadinessStale(application),
                application.getStaleReasonCode(),
                application.getStaleReasonDetail(),
                application.getStaleAt(),
                DossierStaleService.parseDocumentTypes(application.getAffectedDocumentTypes()),
                Boolean.TRUE.equals(application.getReopenRequiredConfirmation()),
                history
        );
    }

    private void recordAutoStaleOnUpload(
            Application application,
            int nextVersion,
            List<String> affectedDocs,
            String staleDetail,
            Instant now
    ) {
        String lenderId = application.getLenderId();
        DossierStaleService staleService = dossierStaleServiceProvider != null
                ? dossierStaleServiceProvider.getIfAvailable()
                : null;
        if (staleService != null) {
            staleService.triggerFileAddedOrReplacedOnLockedApplication(
                    application,
                    nextVersion,
                    affectedDocs,
                    staleDetail,
                    lenderId,
                    now
            );
            return;
        }

        String affectedCsv = DossierStaleService.joinDocumentTypes(affectedDocs);
        if (decisionHistoryRepository != null) {
            Optional<DecisionHistory> previousReady = decisionHistoryRepository
                    .findFirstByApplicationApplicationIdAndDecisionStatusOrderByDecidedAtDesc(
                            application.getApplicationId(),
                            CompletenessStatus.READY_FOR_CREDIT_REVIEW
                    );
            String previousDecisionId = previousReady.map(DecisionHistory::getDecisionId).orElse(null);
            if (previousDecisionId == null) {
                DecisionHistory preservedReady = new DecisionHistory();
                preservedReady.setDecisionId(UUID.randomUUID().toString());
                preservedReady.setApplication(application);
                preservedReady.setLenderId(lenderId);
                preservedReady.setDossierVersion(Math.max(1, nextVersion - 1));
                preservedReady.setDecisionType(DecisionType.SNAPSHOT_VERIFIED);
                preservedReady.setDecisionStatus(CompletenessStatus.READY_FOR_CREDIT_REVIEW);
                preservedReady.setDecidedBy("officer");
                preservedReady.setReviewerName("Cán bộ tín dụng (bản ghi trước STALE)");
                preservedReady.setNote("Bản ghi bất biến của quyết định READY_FOR_CREDIT_REVIEW trước khi khách hàng nộp thay thế chứng từ.");
                preservedReady.setDecidedAt(now.minusSeconds(1));
                decisionHistoryRepository.save(preservedReady);
                previousDecisionId = preservedReady.getDecisionId();
            }

            DecisionHistory staleRecord = new DecisionHistory();
            staleRecord.setDecisionId(UUID.randomUUID().toString());
            staleRecord.setApplication(application);
            staleRecord.setLenderId(lenderId);
            staleRecord.setDossierVersion(nextVersion);
            staleRecord.setDecisionType(DecisionType.MARKED_STALE);
            staleRecord.setDecisionStatus(CompletenessStatus.STALE);
            staleRecord.setDecidedBy("system");
            staleRecord.setReviewerName("Hệ thống kiểm soát thay đổi");
            staleRecord.setStaleReasonCode(StaleReasonCode.FILE_ADDED_OR_REPLACED);
            staleRecord.setAffectedDocumentTypes(affectedCsv);
            staleRecord.setNote(staleDetail);
            staleRecord.setPreviousDecisionId(previousDecisionId);
            staleRecord.setDecidedAt(now);
            decisionHistoryRepository.save(staleRecord);
        }

        AuditLog staleAudit = new AuditLog();
        staleAudit.setAuditLogId(UUID.randomUUID().toString());
        staleAudit.setApplication(application);
        staleAudit.setAction(DossierStaleService.ACTION_DOSSIER_MARKED_STALE);
        staleAudit.setDetails(truncate("applicationId=" + application.getApplicationId()
                + " | version=" + nextVersion
                + " | before=READY_FOR_CREDIT_REVIEW | after=STALE"
                + " | staleReasonCode=" + StaleReasonCode.FILE_ADDED_OR_REPLACED.name()
                + " | affectedDocumentTypes=" + (affectedCsv == null ? "ALL" : affectedCsv)
                + " | staleAt=" + now
                + " | detail=" + staleDetail, AUDIT_DETAILS_MAX_LENGTH));
        staleAudit.setCreatedAt(now);
        auditLogRepository.save(staleAudit);
    }

    private static List<String> inferAffectedDocumentTypes(List<StoredFile> storedFiles) {
        if (storedFiles == null || storedFiles.isEmpty()) {
            return List.of();
        }
        return storedFiles.stream()
                .map(StoredFile::originalFileName)
                .filter(name -> name != null && !name.isBlank())
                .map(name -> {
                    String lower = name.toLowerCase();
                    if (lower.contains("hopdong") || lower.contains("hdld") || lower.contains("labor") || lower.contains("contract")) {
                        return "LABOR_CONTRACT";
                    }
                    if (lower.contains("cccd") || lower.contains("cmnd") || lower.contains("national_id") || lower.contains("id_card")) {
                        return "NATIONAL_ID";
                    }
                    if (lower.contains("saoke") || lower.contains("statement") || lower.contains("luong") || lower.contains("bank")) {
                        return "BANK_STATEMENT";
                    }
                    if (lower.contains("don") || lower.contains("loan") || lower.contains("application") || lower.contains("vay")) {
                        return "LOAN_APPLICATION";
                    }
                    return null;
                })
                .filter(type -> type != null)
                .distinct()
                .toList();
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

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
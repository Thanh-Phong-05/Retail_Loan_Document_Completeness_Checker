
package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.DecisionHistoryItem;
import com.example.retail_loan_document_completeness_checker.dto.DocumentResponse;
import com.example.retail_loan_document_completeness_checker.dto.DossierResponse;
import com.example.retail_loan_document_completeness_checker.dto.ReviewDocumentRequest;
import com.example.retail_loan_document_completeness_checker.dto.UploadDossierRequest;
import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.exceptions.EvidenceExportException;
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
import com.example.retail_loan_document_completeness_checker.models.IntakeInventory;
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
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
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
import java.util.stream.Collectors;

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

    @Value("${app.evidence-export.single-bank-enabled:false}")
    private boolean singleBankExportEnabled;

    @Value("${app.evidence-export.policy-binding:}")
    private String evidencePolicy;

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
        this.decisionHistoryRepository = decisionHistoryProvider != null
                ? decisionHistoryProvider.getIfAvailable()
                : null;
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
        this.lenderContextResolver = lenderContextResolver != null
                ? lenderContextResolver
                : new LenderContextResolver();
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
        this(
                applicationRepository,
                dossierVersionRepository,
                auditLogRepository,
                documentFileRepository,
                confirmOperations,
                workflowCorrelations,
                new LenderContextResolver()
        );
    }

    public DossierPersistenceService(
            ApplicationRepository applicationRepository,
            DossierVersionRepository dossierVersionRepository,
            AuditLogRepository auditLogRepository,
            DocumentFileRepository documentFileRepository
    ) {
        this(
                applicationRepository,
                dossierVersionRepository,
                auditLogRepository,
                documentFileRepository,
                null,
                null,
                new LenderContextResolver()
        );
    }

    public DossierPersistenceService(
            ApplicationRepository applicationRepository,
            DossierVersionRepository dossierVersionRepository,
            AuditLogRepository auditLogRepository
    ) {
        this(applicationRepository, dossierVersionRepository, auditLogRepository, null);
    }

    @Transactional
    public DossierResponse saveUpload(
            UploadDossierRequest request,
            List<StoredFile> storedFiles
    ) {
        return saveUpload(request, storedFiles, null);
    }

    @Transactional
    public DossierResponse saveUpload(
            UploadDossierRequest request,
            List<StoredFile> storedFiles,
            IntakeInventory inventory
    ) {
        return saveUpload(request, storedFiles, inventory, null);
    }

    @Transactional
    public DossierResponse saveUpload(
            UploadDossierRequest request,
            List<StoredFile> storedFiles,
            IntakeInventory inventory,
            String manifestPolicyVersion
    ) {
        String currentLenderId = lenderContextResolver.resolveCurrentLenderId();

        Optional<Application> existing =
                applicationRepository.findByIdForUpdate(request.applicationId());

        Application application = existing.orElseGet(
                () -> newApplication(request, currentLenderId)
        );

        if (existing.isPresent()) {
            lenderContextResolver.requireSameLender(application.getLenderId());
        }

        bindUploadOwner(application, existing.isEmpty());

        String requestId = request.inventory() == null
                ? null
                : request.inventory().requestId();

        if (requestId != null && dossierVersionRepository
                .existsByApplicationApplicationIdAndUploadRequestId(
                        request.applicationId(),
                        requestId
                )) {
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "UPLOAD_ALREADY_RECEIVED",
                    "Duplicate upload",
                    "Lô này đã được lưu. Hãy mở lại hồ sơ để kiểm tra kết quả."
            );
        }

        if (confirmOperations != null
                && confirmOperations.existsByApplicationIdAndStateIn(
                request.applicationId(),
                List.of(
                        ConfirmOperation.State.PENDING,
                        ConfirmOperation.State.COMPLETING,
                        ConfirmOperation.State.RECONCILING,
                        ConfirmOperation.State.REQUIRES_INTERVENTION
                )
        )) {
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "CONFIRM_IN_PROGRESS",
                    "Confirmation in progress",
                    "Upload is blocked while workflow confirmation is unresolved"
            );
        }

        CompletenessStatus previousStatus = application.getCompletenessStatus();
        boolean pendingReopen = application.requiresReopen();

        boolean markStale = existing.isPresent()
                && (previousStatus == CompletenessStatus.READY_FOR_CREDIT_REVIEW
                || pendingReopen);

        Instant now = Instant.now();

        String declaredPolicyHash = manifestPolicyVersion == null ? null
                : DossierSnapshotService.sha256(manifestPolicyVersion.strip());
        boolean contextChanged = !java.util.Objects.equals(application.getProductType(), request.productType())
                || !java.util.Objects.equals(application.getApplicantName(), request.applicantName());
        application.setProductType(request.productType());
        application.setApplicantName(request.applicantName());
        application.setSubmissionDate(LocalDate.now());
        application.setAiAutoApproveBlocked(Boolean.TRUE);

        Optional<DossierVersion> previousVersion = dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(
                        request.applicationId()
                );
        int nextVersion = previousVersion.map(version -> version.getVersionNumber() + 1).orElse(1);

        List<String> inferredAffectedDocs = List.of();
        String staleDetail = null;

        if (markStale) {
            StaleReasonCode reason = staleReasonForUpload(previousVersion.orElse(null), storedFiles,
                    declaredPolicyHash, contextChanged);
            if (reason == StaleReasonCode.FILE_ADDED_OR_REPLACED) {
                inferredAffectedDocs = inferAffectedDocumentTypes(storedFiles);
            }

            if (pendingReopen) {
                // An empty set means every document needs review.
                // Never narrow it on resubmission.
                var prior = DossierStaleService.parseDocumentTypes(
                        application.getAffectedDocumentTypes()
                );

                inferredAffectedDocs = prior.isEmpty() || inferredAffectedDocs.isEmpty()
                        ? List.of()
                        : java.util.stream.Stream.concat(
                        prior.stream(),
                        inferredAffectedDocs.stream()
                ).distinct().toList();
            }

            staleDetail = switch (reason) {
                case POLICY_VERSION_CHANGED -> "Phiên bản chính sách khai báo trong manifest thay đổi. "
                        + "Cần kiểm tra lại toàn bộ hồ sơ v" + nextVersion + " theo chính sách có hiệu lực.";
                case CONTEXT_CHANGED -> "Thông tin người nộp hoặc sản phẩm trong manifest đã thay đổi ở v" + nextVersion + ".";
                case MANIFEST_CHANGED -> "Đã nhập lại manifest ở v" + nextVersion + ". Cần đối chiếu lại danh mục hồ sơ.";
                default -> "Hồ sơ có chứng từ thay thế/bổ sung mới ở phiên bản v"
                        + nextVersion + " sau khi đã chốt READY_FOR_CREDIT_REVIEW.";
            };

            application.setCompletenessStatus(CompletenessStatus.STALE);
            application.setStaleReasonCode(reason);
            application.setStaleReasonDetail(staleDetail);
            application.setStaleAt(now);
            application.setAffectedDocumentTypes(
                    DossierStaleService.joinDocumentTypes(inferredAffectedDocs)
            );
            application.setReopenRequiredConfirmation(true);
        } else {
            application.setCompletenessStatus(CompletenessStatus.INCOMPLETE);
        }

        DossierVersion dossierVersion = new DossierVersion();
        dossierVersion.setDossierVersionId(UUID.randomUUID().toString());
        dossierVersion.setVersionNumber(nextVersion);
        dossierVersion.setCreatedAt(now);
        dossierVersion.setIntakeInventory(inventory);
        dossierVersion.setManifestPolicyVersionHash(declaredPolicyHash);
        dossierVersion.setUploadRequestId(requestId);
        if (EvidencePolicy.read(evidencePolicy, application).version() != null) {
            dossierVersion.setEvidencePolicy(evidencePolicy);
        }

        storedFiles.stream()
                .map(this::toDocument)
                .forEach(dossierVersion::addDocument);

        application.addDossierVersion(dossierVersion);

        applicationRepository.save(application);
        auditLogRepository.save(uploadAuditLog(application, dossierVersion));

        if (markStale) {
            recordAutoStaleOnUpload(
                    application,
                    nextVersion,
                    inferredAffectedDocs,
                    staleDetail,
                    previousStatus,
                    now
            );
        }

        if (camundaEnabled && !dossierVersion.hasBlockedInput()) {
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
        return getAllLatest(
                applicantName,
                SecurityContextHolder.getContext().getAuthentication(),
                Pageable.unpaged()
        );
    }

    private static boolean isStaff(Authentication actor) {
        return PersistedDossierFileScope.isIdentified(actor)
                && (PersistedDossierFileScope.hasRole(actor, "OFFICER")
                || PersistedDossierFileScope.hasRole(actor, "REVIEWER")
                || PersistedDossierFileScope.hasRole(actor, "CHECKER"));
    }

    @Transactional(readOnly = true)
    public List<DossierResponse> getAllLatest(
            String applicantName,
            Authentication actor,
            Pageable pageable
    ) {
        if (!PersistedDossierFileScope.isIdentified(actor)) {
            throw new DossierFileAccessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED"
            );
        }

        String lender = lenderContextResolver.resolveLenderId(actor);
        boolean staff = isStaff(actor);
        String owner = staff ? null : actor.getName();

        String name = applicantName == null || applicantName.isBlank()
                ? null
                : applicantName.trim();

        var versions = dossierVersionRepository
                .findLatestVisible(lender, owner, name, pageable)
                .stream()
                // SQL Server collations can ignore case and trailing spaces.
                // Recheck the exact subject.
                .filter(v -> staff || owner.equals(
                        v.getApplication().getOwnerSubject()
                ))
                .filter(v -> lender.equalsIgnoreCase(
                        LenderContextResolver.normalizeLenderId(
                                v.getApplication().getLenderId()
                        )
                ))
                .toList();

        var result = new ArrayList<DossierResponse>(versions.size());

        // Bound IN clauses even for callers using the unpaged API.
        for (int start = 0; start < versions.size(); start += 100) {
            var batch = versions.subList(
                    start,
                    Math.min(start + 100, versions.size())
            );

            var ids = batch.stream()
                    .map(v -> v.getApplication().getApplicationId())
                    .toList();

            Set<String> confirmed = confirmOperations == null
                    ? Set.of()
                    : Set.copyOf(
                    confirmOperations.findIdsWithState(
                            ids,
                            ConfirmOperation.State.COMPLETED
                    )
            );

            Map<String, List<DecisionHistoryItem>> history =
                    !staff || decisionHistoryRepository == null
                            ? Map.of()
                            : decisionHistoryRepository
                            .findByApplicationApplicationIdInOrderByDecidedAtDesc(ids)
                            .stream()
                            .filter(row -> LenderContextResolver.sameLender(
                                    lender,
                                    row.getLenderId()
                            ))
                            .map(DossierStaleService::toHistoryItem)
                            .collect(Collectors.groupingBy(
                                    DecisionHistoryItem::applicationId
                            ));

            for (var version : batch) {
                var app = version.getApplication();
                String id = app.getApplicationId();

                boolean stale = app.getCompletenessStatus()
                        == CompletenessStatus.STALE
                        || (app.getCompletenessStatus()
                        != CompletenessStatus.READY_FOR_CREDIT_REVIEW
                        && confirmed.contains(id));

                result.add(
                        toResponse(
                                app,
                                version,
                                history.getOrDefault(id, List.of()),
                                stale
                        )
                );
            }
        }

        return result;
    }

    @Transactional(readOnly = true)
    public DocumentFile getDocumentFile(String applicationId, String fileId) {
        if (documentFileRepository == null) {
            throw new DossierNotFoundException(applicationId);
        }

        DocumentFile file = documentFileRepository
                .findByFileIdAndDossierVersionApplicationApplicationId(
                        fileId,
                        applicationId
                )
                .orElseThrow(() -> new DossierNotFoundException(applicationId));

        if (file.getDossierVersion() != null
                && file.getDossierVersion().getApplication() != null) {
            lenderContextResolver.requireSameLender(
                    file.getDossierVersion().getApplication().getLenderId()
            );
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

        if (latestVersion.hasBlockedInput()) {
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "INCOMPLETE_INTAKE",
                    "Incomplete intake",
                    "Resolve blocked files before document review"
            );
        }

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
                throw new IllegalArgumentException(
                        "Decision must be ACCEPTED or REJECTED"
                );
            }
        }

        Integer source = request.reviewerPageAnchor();
        if (source != null && (source < 1 || source > document.getPageCount() || normalizedDecision == null)) {
            throw new IllegalArgumentException("Invalid review source page or missing decision");
        }
        document.setReviewerPageAnchor(source);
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

        if (application.getCompletenessStatus()
                != CompletenessStatus.READY_FOR_CREDIT_REVIEW
                && application.getCompletenessStatus() != CompletenessStatus.STALE) {
            application.setCompletenessStatus(
                    evaluateEffectivePreReviewStatus(latestVersion.getDocuments())
            );
        }

        AuditLog audit = new AuditLog();
        audit.setAuditLogId(UUID.randomUUID().toString());
        audit.setAction("DOCUMENT_REVIEWED");
        audit.captureRetention(latestVersion);
        document.setReviewAuditId(audit.getAuditLogId());
        audit.setDetails(truncate(
                String.format(
                        "fileId=%s;version=%d;page=%s;aiType=%s;overrideType=%s;aiStatus=%s;decision=%s;actor=%s;note=%s",
                        document.getFileId(), latestVersion.getVersionNumber(), source,
                        document.getDocType(),
                        document.getReviewerOverrideDocType(),
                        document.getStatus(),
                        document.getReviewerDecision(),
                        actorId,
                        document.getReviewerNote() != null
                                ? document.getReviewerNote()
                                : ""
                ),
                AUDIT_DETAILS_MAX_LENGTH
        ));
        audit.setCreatedAt(Instant.now());
        audit.setApplication(application);

        auditLogRepository.save(audit);
        applicationRepository.save(application);

        return toResponse(application, latestVersion);
    }

    void requireExportable(
            Application application,
            DossierVersion version,
            boolean current
    ) {
        if (version.hasBlockedInput()) {
            throw new EvidenceExportException(
                    HttpStatus.CONFLICT,
                    "INCOMPLETE_INTAKE",
                    "Resolve blocked files before exporting this version"
            );
        }

        if (version.blocksEvidenceExport()) {
            throw new EvidenceExportException(
                    HttpStatus.CONFLICT,
                    "EVIDENCE_EXPORT_RESTRICTED",
                    "This version is not available for export"
            );
        }

        if (current && (application.requiresReopen() || isReadinessStale(application))) {
            throw new EvidenceExportException(
                    HttpStatus.CONFLICT,
                    "EVIDENCE_EXPORT_STALE",
                    "Review the changed dossier before exporting"
            );
        }
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public Map<String, Object> exportEvidencePackage(
            String applicationId,
            String exportedBy
    ) {
        Application application = applicationRepository.findByIdForUpdate(applicationId)
                .filter(row -> applicationId.equals(row.getApplicationId()))
                .orElseThrow(() -> new DossierNotFoundException(applicationId));

        lenderContextResolver.requireSameLender(application.getLenderId());

        DossierVersion version = dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));

        if (!singleBankExportEnabled
                && (!application.hasAssignedLender()
                || !lenderContextResolver.hasExplicitLender(
                SecurityContextHolder.getContext().getAuthentication()
        ))) {
            throw new EvidenceExportException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "EVIDENCE_EXPORT_SCOPE_UNAVAILABLE",
                    "Evidence export requires a verified bank scope"
            );
        }

        requireExportable(application, version, true);

        Map<String, Object> exportMeta = new LinkedHashMap<>();
        String exportId = UUID.randomUUID().toString();
        Instant now = Instant.now();

        exportMeta.put("exportId", exportId);
        exportMeta.put("exportedAt", now.toString());
        exportMeta.put("exportedBy", PiiMaskingUtil.maskText(exportedBy));
        exportMeta.put("mode", "FROZEN_SNAPSHOT");
        exportMeta.put("retention_class", version.getRetentionClass());
        exportMeta.put("deletion_or_hold_state", version.getDeletionOrHoldState());
        exportMeta.put("policyVersion", EvidencePolicy.read(version.getEvidencePolicy(), application).version());
        exportMeta.put(
                "disclaimer",
                "Bản xuất xác nhận tính đầy đủ hồ sơ tại thời điểm chụp dữ liệu; "
                        + "không xác thực giấy tờ thật/giả, không phải quyết định "
                        + "phê duyệt tín dụng hay giải ngân."
        );

        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("applicationId", PiiMaskingUtil.maskText(application.getApplicationId()));
        scope.put("lenderId", application.getLenderId());
        scope.put("productType", PiiMaskingUtil.maskText(application.getProductType()));
        scope.put("applicantName", PiiMaskingUtil.maskText(application.getApplicantName()));
        scope.put("dossierVersion", version.getVersionNumber());
        scope.put("manifestHash", "db-manifest-" + version.getDossierVersionId());
        scope.put(
                "submissionDate",
                application.getSubmissionDate() != null
                        ? application.getSubmissionDate().toString()
                        : null
        );
        scope.put(
                "versionCreatedAt",
                version.getCreatedAt() != null
                        ? version.getCreatedAt().toString()
                        : null
        );
        scope.put(
                "completenessStatus",
                application.getCompletenessStatus() != null
                        ? application.getCompletenessStatus().name()
                        : null
        );
        scope.put("readinessStale", false);

        var docs = version.getDocuments().stream()
                .sorted(Comparator.comparing(
                        DocumentFile::getFileId,
                        Comparator.nullsLast(String::compareTo)
                ))
                .map(doc -> {
                    Map<String, Object> item = new LinkedHashMap<>();

                    item.put("fileId", doc.getFileId());
                    item.put("fileName", PiiMaskingUtil.maskText(doc.getFileName()));
                    item.put("contentType", doc.getContentType());
                    item.put("fileSize", doc.getFileSize());
                    item.put("fileHashSha256", doc.getFileHashSha256());
                    item.put("pageCount", doc.getPageCount());
                    item.put(
                            "machineDocType",
                            doc.getDocType() != null ? doc.getDocType().name() : null
                    );
                    item.put(
                            "machineStatus",
                            doc.getStatus() != null ? doc.getStatus().name() : null
                    );

                    DocType effectiveType = doc.getReviewerOverrideDocType() != null
                            ? doc.getReviewerOverrideDocType()
                            : doc.getDocType();

                    item.put(
                            "effectiveDocType",
                            effectiveType != null ? effectiveType.name() : null
                    );

                    item.put("pageAnchor", doc.getPageAnchor());
                    item.put("reason", PiiMaskingUtil.maskText(resolveReason(doc)));
                    item.put("missingPeriod", PiiMaskingUtil.maskText(doc.getMissingPeriod()));
                    item.put("reviewerDecision", doc.getReviewerDecision());
                    item.put(
                            "reviewerOverrideDocType",
                            doc.getReviewerOverrideDocType() != null
                                    ? doc.getReviewerOverrideDocType().name()
                                    : null
                    );
                    item.put("reviewerNote", PiiMaskingUtil.maskText(doc.getReviewerNote()));
                    item.put("reviewedBy", PiiMaskingUtil.maskText(doc.getReviewedBy()));
                    item.put(
                            "reviewedAt",
                            doc.getReviewedAt() != null
                                    ? doc.getReviewedAt().toString()
                                    : null
                    );

                    return item;
                })
                .toList();

        var history = EvidenceHistory.load(
                version,
                confirmOperations,
                auditLogRepository
        );

        var confirmations = history.confirmation().stream()
                .map(op -> {
                    Map<String, Object> item = new LinkedHashMap<>();

                    item.put("operationId", op.getId());
                    item.put("dossierVersion", op.getDossierVersion());
                    item.put("state", op.getState().name());
                    item.put("reviewerName", PiiMaskingUtil.maskText(op.getReviewerName()));
                    item.put("actorId", PiiMaskingUtil.maskText(op.getActorId()));
                    item.put("actorRole", op.getActorRole());
                    item.put("note", PiiMaskingUtil.maskText(op.getNote()));
                    item.put(
                            "evidenceValidUntil",
                            op.getEvidenceValidUntil() != null
                                    ? op.getEvidenceValidUntil().toString()
                                    : null
                    );
                    item.put("auditLogId", op.getAuditLogId());
                    item.put(
                            "confirmedAt",
                            op.getUpdatedAt() != null
                                    ? op.getUpdatedAt().toString()
                                    : null
                    );

                    return item;
                })
                .toList();

        var auditTrail = history.audit().stream()
                .map(log -> {
                    Map<String, Object> item = new LinkedHashMap<>();

                    item.put("auditLogId", log.getAuditLogId());
                    item.put("action", log.getAction());
                    item.put("details", PiiMaskingUtil.maskText(log.getDetails()));
                    item.put(
                            "createdAt",
                            log.getCreatedAt() != null
                                    ? log.getCreatedAt().toString()
                                    : null
                    );

                    return item;
                })
                .toList();

        Map<String, Object> pkg = new LinkedHashMap<>();
        pkg.put("exportMetadata", exportMeta);
        pkg.put("scope", scope);
        pkg.put("documents", docs);
        pkg.put("confirmations", confirmations);
        pkg.put("auditTrail", auditTrail);

        auditLogRepository.save(
                EvidenceHistory.exported(version, exportId, now, exportedBy, "JSON")
        );

        return pkg;
    }

    private CompletenessStatus evaluateEffectivePreReviewStatus(
            List<DocumentFile> documents
    ) {
        Map<DocType, Boolean> validByType = new LinkedHashMap<>();
        Map<DocType, DocStatus> statusByType = new LinkedHashMap<>();

        for (DocumentFile doc : documents) {
            DocType effectiveType = SalariedLoanChecklist.effectiveType(doc);

            if (effectiveType == null || effectiveType == DocType.UNKNOWN) {
                continue;
            }

            boolean accepted = "ACCEPTED".equalsIgnoreCase(doc.getReviewerDecision());
            boolean rejected = "REJECTED".equalsIgnoreCase(doc.getReviewerDecision());
            boolean isValid = !rejected && (accepted || doc.getStatus() == DocStatus.VALID);

            validByType.merge(effectiveType, isValid, (a, b) -> a || b);
            statusByType.putIfAbsent(effectiveType, doc.getStatus());

            if (isValid) {
                statusByType.put(effectiveType, DocStatus.VALID);
            }
        }

        for (DocType req : SalariedLoanChecklist.REQUIRED) {
            if (!statusByType.containsKey(req)) {
                return CompletenessStatus.INCOMPLETE;
            }

            if (!Boolean.TRUE.equals(validByType.get(req))) {
                DocStatus st = statusByType.get(req);

                if (req == DocType.NATIONAL_ID
                        && st == DocStatus.MISSING_BACK_SIDE) {
                    return CompletenessStatus.INCOMPLETE;
                }

                if (req == DocType.BANK_STATEMENT
                        && st == DocStatus.PERIOD_GAP) {
                    return CompletenessStatus.INCOMPLETE;
                }
            }
        }

        return CompletenessStatus.REVIEW_NEEDED;
    }

    boolean isReadinessStale(Application application) {
        if (confirmOperations == null) {
            return false;
        }

        if (application.getCompletenessStatus()
                == CompletenessStatus.READY_FOR_CREDIT_REVIEW) {
            return false;
        }

        return confirmOperations.existsByApplicationIdAndStateIn(
                application.getApplicationId(),
                List.of(ConfirmOperation.State.COMPLETED)
        );
    }

    private Application newApplication(
            UploadDossierRequest request,
            String lenderId
    ) {
        Application application = new Application();
        application.setApplicationId(request.applicationId());
        application.setLenderId(lenderId);
        application.setAiAutoApproveBlocked(Boolean.TRUE);
        return application;
    }

    private void bindUploadOwner(Application application, boolean isNew) {
        Authentication actor =
                SecurityContextHolder.getContext().getAuthentication();

        boolean customer = PersistedDossierFileScope.isIdentified(actor)
                && PersistedDossierFileScope.hasRole(actor, "CUSTOMER");

        String subject = customer ? actor.getName() : null;

        if (subject != null && subject.length() > 200) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "FILE_ACCESS_DENIED"
            );
        }

        if (isNew) {
            application.setOwnerSubject(subject);
        } else if ((application.getOwnerSubject() != null || customer)
                && (subject == null || !subject.equals(application.getOwnerSubject()))) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "FILE_ACCESS_DENIED"
            );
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
        document.setPageCount(storedFile.pageCount());
        document.setFileHashSha256(storedFile.sha256());
        document.setStatus(DocStatus.PENDING);

        return document;
    }

    private AuditLog uploadAuditLog(
            Application application,
            DossierVersion version
    ) {
        AuditLog auditLog = new AuditLog();

        auditLog.setAuditLogId(UUID.randomUUID().toString());
        auditLog.setAction("DOSSIER_UPLOADED");
        auditLog.setDetails(truncate(
                "Created dossier version " + version.getVersionNumber()
                        + " with " + version.getDocuments().size()
                        + " document(s) [lender=" + application.getLenderId() + "]"
                        + (version.getIntakeInventory() == null
                        ? ""
                        : " batch=" + version.getIntakeInventory().batchId()
                        + " declared=" + version.getIntakeInventory().declaredCount()
                        + " quarantined=" + version.getIntakeInventory().items().stream()
                        .filter(item -> "QUARANTINED".equals(item.state()))
                        .count()),
                AUDIT_DETAILS_MAX_LENGTH
        ));

        auditLog.setCreatedAt(Instant.now());
        auditLog.setApplication(application);

        return auditLog;
    }

    private DossierResponse toResponse(
            Application application,
            DossierVersion version
    ) {
        boolean staff = isStaff(
                SecurityContextHolder.getContext().getAuthentication()
        );

        List<DecisionHistoryItem> history =
                !staff || decisionHistoryRepository == null
                        ? List.of()
                        : decisionHistoryRepository
                        .findByApplicationApplicationIdOrderByDecidedAtDesc(
                                application.getApplicationId()
                        )
                        .stream()
                        .filter(row -> LenderContextResolver.sameLender(
                                application.getLenderId(),
                                row.getLenderId()
                        ))
                        .map(DossierStaleService::toHistoryItem)
                        .toList();

        return toResponse(
                application,
                version,
                history,
                application.getCompletenessStatus() == CompletenessStatus.STALE
                        || isReadinessStale(application)
        );
    }

    private DossierResponse toResponse(
            Application application,
            DossierVersion version,
            List<DecisionHistoryItem> history,
            boolean stale
    ) {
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
                        document.getReviewedAt(),
                        document.getReviewerPageAnchor(),
                        com.example.retail_loan_document_completeness_checker.dto.SourcePage.from(document)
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
                application.getLenderId(),
                stale,
                application.getStaleReasonCode(),
                application.getStaleReasonDetail(),
                application.getStaleAt(),
                DossierStaleService.parseDocumentTypes(
                        application.getAffectedDocumentTypes()
                ),
                Boolean.TRUE.equals(application.getReopenRequiredConfirmation()),
                history,
                version.getIntakeInventory()
        );
    }

    private static StaleReasonCode staleReasonForUpload(DossierVersion previous, List<StoredFile> files,
                                                        String declaredPolicyHash, boolean contextChanged) {
        if (declaredPolicyHash == null || previous == null) {
            return StaleReasonCode.FILE_ADDED_OR_REPLACED;
        }
        // A policy or context change requires a full review even when files also changed.
        String priorPolicy = previous.getManifestPolicyVersionHash();
        if (priorPolicy != null && !priorPolicy.equals(declaredPolicyHash)) {
            return StaleReasonCode.POLICY_VERSION_CHANGED;
        }
        if (contextChanged) return StaleReasonCode.CONTEXT_CHANGED;
        // Ignore multipart order and generated IDs, but retain repeated file hashes.
        var oldHashes = previous.getDocuments().stream().map(DocumentFile::getFileHashSha256)
                .sorted(Comparator.nullsLast(String::compareTo)).toList();
        var newHashes = files.stream().map(StoredFile::sha256).sorted().toList();
        return oldHashes.equals(newHashes) ? StaleReasonCode.MANIFEST_CHANGED : StaleReasonCode.FILE_ADDED_OR_REPLACED;
    }

    private void recordAutoStaleOnUpload(
            Application application,
            int nextVersion,
            List<String> affectedDocs,
            String staleDetail,
            CompletenessStatus previousStatus,
            Instant now
    ) {
        String lenderId = application.getLenderId();

        DossierStaleService staleService = dossierStaleServiceProvider != null
                ? dossierStaleServiceProvider.getIfAvailable()
                : null;

        if (staleService != null) {
            staleService.recordStaleUploadOnLockedApplication(
                    application,
                    nextVersion,
                    affectedDocs,
                    staleDetail,
                    previousStatus,
                    now
            );
            return;
        }

        String affectedCsv = DossierStaleService.joinDocumentTypes(affectedDocs);

        if (decisionHistoryRepository != null) {
            boolean wasReady =
                    previousStatus == CompletenessStatus.READY_FOR_CREDIT_REVIEW;

            String previousDecisionId = decisionHistoryRepository
                    .findFirstByApplicationApplicationIdAndDecisionStatusOrderByDecidedAtDesc(
                            application.getApplicationId(),
                            wasReady
                                    ? previousStatus
                                    : CompletenessStatus.STALE
                    )
                    .map(DecisionHistory::getDecisionId)
                    .orElse(null);

            if (wasReady && previousDecisionId == null) {
                DecisionHistory preservedReady = new DecisionHistory();

                preservedReady.setDecisionId(UUID.randomUUID().toString());
                preservedReady.setApplication(application);
                preservedReady.setLenderId(lenderId);
                preservedReady.setDossierVersion(Math.max(1, nextVersion - 1));
                preservedReady.setDecisionType(DecisionType.SNAPSHOT_VERIFIED);
                preservedReady.setDecisionStatus(
                        CompletenessStatus.READY_FOR_CREDIT_REVIEW
                );
                preservedReady.setDecidedBy("officer");
                preservedReady.setReviewerName(
                        "Cán bộ tín dụng (bản ghi trước STALE)"
                );
                preservedReady.setNote(
                        "Bản ghi bất biến của quyết định READY_FOR_CREDIT_REVIEW "
                                + "trước khi tiếp nhận phiên bản hồ sơ mới."
                );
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
            staleRecord.setStaleReasonCode(application.getStaleReasonCode());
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
        staleAudit.setDetails(truncate(
                "applicationId=" + application.getApplicationId()
                        + " | version=" + nextVersion
                        + " | before=" + previousStatus
                        + " | after=STALE"
                        + " | staleReasonCode="
                        + application.getStaleReasonCode().name()
                        + " | affectedDocumentTypes="
                        + (affectedCsv == null ? "ALL" : affectedCsv)
                        + " | staleAt=" + now
                        + " | detail=" + staleDetail,
                AUDIT_DETAILS_MAX_LENGTH
        ));
        staleAudit.setCreatedAt(now);

        auditLogRepository.save(staleAudit);
    }

    private static List<String> inferAffectedDocumentTypes(
            List<StoredFile> storedFiles
    ) {
        if (storedFiles == null || storedFiles.isEmpty()) {
            return List.of();
        }

        return storedFiles.stream()
                .map(StoredFile::originalFileName)
                .filter(name -> name != null && !name.isBlank())
                .map(name -> {
                    String lower = name.toLowerCase();

                    if (lower.contains("hopdong")
                            || lower.contains("hdld")
                            || lower.contains("labor")
                            || lower.contains("contract")) {
                        return "LABOR_CONTRACT";
                    }

                    if (lower.contains("cccd")
                            || lower.contains("cmnd")
                            || lower.contains("national_id")
                            || lower.contains("id_card")) {
                        return "NATIONAL_ID";
                    }

                    if (lower.contains("saoke")
                            || lower.contains("statement")
                            || lower.contains("luong")
                            || lower.contains("bank")) {
                        return "BANK_STATEMENT";
                    }

                    if (lower.contains("don")
                            || lower.contains("loan")
                            || lower.contains("application")
                            || lower.contains("vay")) {
                        return "LOAN_APPLICATION";
                    }

                    return null;
                })
                .filter(type -> type != null)
                .distinct()
                .toList();
    }

    private String resolveReason(DocumentFile document) {
        if (document.getCompletenessResults() == null
                || document.getCompletenessResults().isEmpty()) {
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

        return value.length() <= maxLength
                ? value
                : value.substring(0, maxLength);
    }
}

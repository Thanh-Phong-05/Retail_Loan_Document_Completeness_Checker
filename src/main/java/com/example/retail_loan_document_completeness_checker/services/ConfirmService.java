package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.ConfirmDossierRequest;
import com.example.retail_loan_document_completeness_checker.dto.ConfirmDossierResponse;
import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DecisionHistory;
import com.example.retail_loan_document_completeness_checker.models.DecisionType;
import com.example.retail_loan_document_completeness_checker.models.DossierDecisionHistory;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DecisionHistoryRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierDecisionHistoryRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.security.ConfirmAuthorizationService;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class ConfirmService {

    private final ConfirmAuthorizationService authorization;
    private final ApplicationRepository applications;
    private final DossierVersionRepository versions;
    private final AuditLogRepository auditLogs;
    private final ConfirmEligibilityFactsProvider persistedFacts;
    private final ObjectProvider<ConfirmReviewFactsSource> reviewFactsSources;
    private final ObjectProvider<ConfirmWorkflowGateway> workflowGateways;
    private final ObjectProvider<DecisionHistoryRepository> decisionHistories;
    private final ConfirmEligibilityService eligibility = new ConfirmEligibilityService();

    private LenderContextResolver lenderContextResolver = new LenderContextResolver();
    private ObjectProvider<DossierDecisionHistoryRepository> dossierDecisionHistoryRepositoryProvider;

    @Autowired
    public ConfirmService(ConfirmAuthorizationService authorization,
                          ApplicationRepository applications,
                          DossierVersionRepository versions,
                          AuditLogRepository auditLogs,
                          ConfirmEligibilityFactsProvider persistedFacts,
                          ObjectProvider<ConfirmReviewFactsSource> reviewFactsSources,
                          ObjectProvider<ConfirmWorkflowGateway> workflowGateways,
                          ObjectProvider<DecisionHistoryRepository> decisionHistories) {
        this.authorization = authorization;
        this.applications = applications;
        this.versions = versions;
        this.auditLogs = auditLogs;
        this.persistedFacts = persistedFacts;
        this.reviewFactsSources = reviewFactsSources;
        this.workflowGateways = workflowGateways;
        this.decisionHistories = decisionHistories;
    }

    public ConfirmService(ConfirmAuthorizationService authorization,
                          ApplicationRepository applications,
                          DossierVersionRepository versions,
                          AuditLogRepository auditLogs,
                          ConfirmEligibilityFactsProvider persistedFacts,
                          ObjectProvider<ConfirmReviewFactsSource> reviewFactsSources,
                          ObjectProvider<ConfirmWorkflowGateway> workflowGateways) {
        this(authorization, applications, versions, auditLogs, persistedFacts,
                reviewFactsSources, workflowGateways, null);
    }

    @Autowired(required = false)
    public void setLenderContextResolver(LenderContextResolver lenderContextResolver) {
        if (lenderContextResolver != null) {
            this.lenderContextResolver = lenderContextResolver;
        }
    }

    @Autowired(required = false)
    public void setDossierDecisionHistoryRepositoryProvider(
            ObjectProvider<DossierDecisionHistoryRepository> provider) {
        this.dossierDecisionHistoryRepositoryProvider = provider;
    }

    @Transactional
    public ConfirmDossierResponse confirm(String applicationId, ConfirmDossierRequest request,
                                          Authentication actor) {
        authorization.requireAccess(actor, applicationId);

        Application application = applications.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(actor, application.getLenderId());

        var current = versions.findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        long currentVersion = current.getVersionNumber();
        if (currentVersion != request.expectedVersion()) {
            throw failure(HttpStatus.CONFLICT, "STALE_DOSSIER_VERSION", "Stale dossier version",
                    "The expected dossier version is no longer current");
        }
        if (current.hasBlockedInput()) {
            throw failure(HttpStatus.CONFLICT, "INCOMPLETE_INTAKE", "Incomplete intake", "Resolve blocked files before confirmation");
        }
        if (application.getCompletenessStatus() == CompletenessStatus.READY_FOR_CREDIT_REVIEW) {
            throw failure(HttpStatus.CONFLICT, "DOSSIER_ALREADY_CONFIRMED", "Dossier already confirmed",
                    "This dossier version has already been confirmed");
        }
        if (application.requiresReopen()) {
            throw failure(HttpStatus.CONFLICT, "DOSSIER_STALE_RECONFIRM_REQUIRED", "Dossier is STALE",
                    "Hồ sơ đang ở trạng thái STALE; nút bàn giao cũ đã bị khóa. Cán bộ phải mở lại rà soát và xác nhận phần bị ảnh hưởng trước khi chốt lại.");
        }

        var stored = persistedFacts.read(applicationId, request.expectedVersion());
        if (stored.status() != ConfirmEligibilityFactsProvider.ReadStatus.CURRENT_VERSION_READ
                || stored.versions() == null || stored.versions().dossierVersion() != currentVersion) {
            throw failure(HttpStatus.SERVICE_UNAVAILABLE, "CONFIRM_FACTS_UNAVAILABLE", "Review facts unavailable",
                    "Persisted dossier facts could not be verified");
        }

        ConfirmReviewFactsSource source = reviewFactsSources.getIfAvailable();
        if (source == null) {
            throw factsUnavailable();
        }
        ConfirmReviewFactsSource.ReviewFacts reviewed;
        try {
            reviewed = source.read(applicationId, currentVersion);
        } catch (RuntimeException exception) {
            throw factsUnavailable();
        }
        if (reviewed == null) {
            throw factsUnavailable();
        }
        var persistedVersion = stored.versions();
        var versionFacts = new ConfirmEligibilityService.VersionFacts(
                persistedVersion.applicationId(), persistedVersion.dossierVersion(),
                persistedVersion.latestVersion(), reviewed.evaluationVersion());
        var decision = eligibility.evaluate(versionFacts, reviewed.snapshot(), reviewed.checklist());
        if (decision == ConfirmEligibilityService.Decision.INDETERMINATE) {
            throw factsUnavailable();
        }
        if (decision == ConfirmEligibilityService.Decision.NOT_ELIGIBLE) {
            throw failure(HttpStatus.CONFLICT, "DOSSIER_NOT_ELIGIBLE", "Dossier not eligible",
                    eligibility.explainNotEligible(versionFacts, reviewed.snapshot(), reviewed.checklist()));
        }
        if (Instant.now().isAfter(reviewed.snapshot().evidenceValidUntil())) {
            throw failure(HttpStatus.CONFLICT, "DOSSIER_REVIEW_EXPIRED", "Review snapshot expired",
                    "The verified evidence validity period has expired");
        }

        ConfirmWorkflowGateway gateway = workflowGateways.getIfAvailable();
        if (gateway == null) {
            throw workflowUnavailable();
        }
        ConfirmWorkflowGateway.TaskState taskState;
        try {
            taskState = gateway.inspect(applicationId, currentVersion);
        } catch (RuntimeException exception) {
            throw workflowUnavailable();
        }
        if (taskState != ConfirmWorkflowGateway.TaskState.VERIFIED_ABSENT) {
            throw workflowUnavailable();
        }

        CompletenessStatus previous = application.getCompletenessStatus();
        String actorId = actor.getName();
        String details = auditDetails(applicationId, currentVersion, previous,
                actorId, request.reviewerName(), request.note());
        if (details.length() > 1000) {
            throw failure(HttpStatus.BAD_REQUEST, "CONFIRM_AUDIT_TOO_LONG", "Confirmation audit too long",
                    "Actor, reviewer name and note cannot fit in the existing audit details column");
        }

        Instant now = Instant.now();
        String resolvedLenderId = LenderContextResolver.normalizeLenderId(application.getLenderId());
        application.setCompletenessStatus(CompletenessStatus.READY_FOR_CREDIT_REVIEW);
        application.clearActiveStaleState();
        applications.saveAndFlush(application);

        AuditLog audit = new AuditLog();
        audit.setAuditLogId(UUID.randomUUID().toString());
        audit.setAction("DOSSIER_CONFIRMED");
        audit.setDetails(details);
        audit.setCreatedAt(now);
        audit.setApplication(application);
        auditLogs.saveAndFlush(audit);

        DecisionHistoryRepository historyRepo = decisionHistories != null ? decisionHistories.getIfAvailable() : null;
        if (historyRepo != null) {
            DecisionHistory decisionRecord = new DecisionHistory();
            decisionRecord.setDecisionId(UUID.randomUUID().toString());
            decisionRecord.setApplication(application);
            decisionRecord.setLenderId(resolvedLenderId);
            decisionRecord.setDossierVersion((int) currentVersion);
            decisionRecord.setDecisionType(DecisionType.SNAPSHOT_VERIFIED);
            decisionRecord.setDecisionStatus(CompletenessStatus.READY_FOR_CREDIT_REVIEW);
            decisionRecord.setDecidedBy(actorId);
            decisionRecord.setReviewerName(request.reviewerName());
            decisionRecord.setNote(request.note());
            decisionRecord.setDecidedAt(now);
            historyRepo.saveAndFlush(decisionRecord);
        }

        DossierDecisionHistoryRepository govRepo = dossierDecisionHistoryRepositoryProvider != null
                ? dossierDecisionHistoryRepositoryProvider.getIfAvailable()
                : null;
        if (govRepo != null) {
            String actorRole = actor.getAuthorities() == null
                    ? "ROLE_STAFF"
                    : actor.getAuthorities().stream()
                    .map(a -> a.getAuthority())
                    .filter(a -> a != null && a.startsWith("ROLE_"))
                    .findFirst()
                    .orElse("ROLE_STAFF");
            DossierDecisionHistory govRecord = new DossierDecisionHistory();
            govRecord.setDecisionId(UUID.randomUUID().toString());
            govRecord.setApplicationId(applicationId);
            govRecord.setDossierVersion((int) currentVersion);
            govRecord.setLenderId(resolvedLenderId);
            govRecord.setDecisionType("DOSSIER_CONFIRMED");
            govRecord.setActorId(actorId);
            govRecord.setActorRole(actorRole);
            govRecord.setReasonCode("READY_FOR_CREDIT_REVIEW");
            govRecord.setComment(request.note() != null && request.note().length() > 1000
                    ? request.note().substring(0, 1000)
                    : request.note());
            govRecord.setCreatedAt(now);
            govRepo.save(govRecord);
        }

        return new ConfirmDossierResponse(applicationId, currentVersion,
                CompletenessStatus.READY_FOR_CREDIT_REVIEW, audit.getAuditLogId(), now,
                "VERIFIED_NO_OPEN_TASK");
    }

    private static String auditDetails(String applicationId, long version, CompletenessStatus previous,
                                       String actorId, String reviewerName, String note) {
        return "applicationId=" + applicationId.length() + ":" + applicationId
                + ";version=" + version + ";before=" + previous
                + ";after=READY_FOR_CREDIT_REVIEW;actor=" + actorId.length() + ":" + actorId
                + ";reviewerName=" + reviewerName.length() + ":" + reviewerName
                + ";note=" + (note == null ? "null" : note.length() + ":" + note);
    }

    private static ConfirmException factsUnavailable() {
        return failure(HttpStatus.SERVICE_UNAVAILABLE, "CONFIRM_FACTS_UNAVAILABLE", "Review facts unavailable",
                "An authoritative review snapshot and checklist are not available");
    }

    private static ConfirmException workflowUnavailable() {
        return failure(HttpStatus.SERVICE_UNAVAILABLE, "CONFIRM_WORKFLOW_UNAVAILABLE", "Workflow unavailable",
                "Open Camunda task state or safe completion could not be verified");
    }

    private static ConfirmException failure(HttpStatus status, String code, String title, String detail) {
        return new ConfirmException(status, code, title, detail);
    }
}
package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.CreateExceptionRequest;
import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.DecideExceptionRequest;
import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.DecisionHistoryDto;
import com.example.retail_loan_document_completeness_checker.dto.ExceptionGovernanceDtos.ExceptionRequestDto;
import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DossierDecisionHistory;
import com.example.retail_loan_document_completeness_checker.models.DossierSnapshot;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.models.ExceptionRequest;
import com.example.retail_loan_document_completeness_checker.models.WorkflowCorrelation;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierDecisionHistoryRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierSnapshotRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ExceptionRequestRepository;
import com.example.retail_loan_document_completeness_checker.repositories.WorkflowCorrelationRepository;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import com.example.retail_loan_document_completeness_checker.security.PersistedDossierFileScope;
import io.camunda.zeebe.client.ZeebeClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class ExceptionReviewService {

    private static final Logger log = LoggerFactory.getLogger(ExceptionReviewService.class);
    private static final int AUDIT_DETAILS_MAX_LENGTH = 1000;
    private static final int DEFAULT_EXPIRY_DAYS = 14;

    private static final Set<String> STATUTORY_BLOCKED_TYPES = Set.of(
            "NATIONAL_ID",
            "MISSING_NATIONAL_ID",
            "CCCD",
            "CMND",
            "ID_CARD",
            "IDENTITY_DOCUMENT",
            "MISSING_IDENTITY",
            "KYC_MANDATORY",
            "AML_MANDATORY",
            "STATUTORY_MANDATORY",
            "LEGAL_MANDATORY"
    );

    private final ApplicationRepository applicationRepository;
    private final DossierVersionRepository dossierVersionRepository;
    private final ExceptionRequestRepository exceptionRepository;
    private final DossierSnapshotRepository snapshotRepository;
    private final DossierDecisionHistoryRepository decisionHistoryRepository;
    private final AuditLogRepository auditLogRepository;
    private final WorkflowCorrelationRepository workflowCorrelationRepository;
    private final ObjectProvider<ZeebeClient> zeebeClients;
    private final LenderContextResolver lenderContextResolver;

    public ExceptionReviewService(
            ApplicationRepository applicationRepository,
            DossierVersionRepository dossierVersionRepository,
            ExceptionRequestRepository exceptionRepository,
            DossierSnapshotRepository snapshotRepository,
            DossierDecisionHistoryRepository decisionHistoryRepository,
            AuditLogRepository auditLogRepository,
            WorkflowCorrelationRepository workflowCorrelationRepository,
            ObjectProvider<ZeebeClient> zeebeClients,
            LenderContextResolver lenderContextResolver
    ) {
        this.applicationRepository = applicationRepository;
        this.dossierVersionRepository = dossierVersionRepository;
        this.exceptionRepository = exceptionRepository;
        this.snapshotRepository = snapshotRepository;
        this.decisionHistoryRepository = decisionHistoryRepository;
        this.auditLogRepository = auditLogRepository;
        this.workflowCorrelationRepository = workflowCorrelationRepository;
        this.zeebeClients = zeebeClients;
        this.lenderContextResolver = lenderContextResolver;
    }

    @Transactional
    public ExceptionRequestDto requestException(
            String applicationId,
            CreateExceptionRequest request,
            Authentication actor
    ) {
        requireMakerRole(actor);
        if (request == null) {
            throw new IllegalArgumentException("Exception request body must not be null");
        }
        if (request.exceptionType() == null || request.exceptionType().isBlank()) {
            throw new IllegalArgumentException("exceptionType must not be blank");
        }
        if (request.justification() == null || request.justification().isBlank()) {
            throw new IllegalArgumentException("justification must not be blank");
        }

        String normalizedType = request.exceptionType().trim().toUpperCase(Locale.ROOT);
        if (isStatutoryRequirement(normalizedType)) {
            throw new ConfirmException(
                    HttpStatus.BAD_REQUEST,
                    "STATUTORY_EXCEPTION_FORBIDDEN",
                    "Statutory requirement exception forbidden",
                    "Mandatory legal or identity requirements such as " + normalizedType + " cannot be waived by exception"
            );
        }

        Application application = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(actor, application.getLenderId());

        int targetVersion = resolveVersionNumber(applicationId, request.dossierVersion());

        if (exceptionRepository.existsByApplicationIdAndDossierVersionAndStatus(
                applicationId, targetVersion, "PENDING_APPROVAL")) {
            throw new ConfirmException(HttpStatus.CONFLICT, "EXCEPTION_ALREADY_PENDING",
                    "Pending exception already exists",
                    "An exception request is already awaiting Checker approval for this dossier version");
        }

        String snapshotSha256 = snapshotRepository
                .findByApplicationIdAndDossierVersion(applicationId, targetVersion)
                .map(DossierSnapshot::getSnapshotSha256)
                .orElse(null);

        Instant now = Instant.now();
        String makerRole = PersistedDossierFileScope.hasRole(actor, "REVIEWER") ? "ROLE_REVIEWER" : "ROLE_OFFICER";
        String appLenderId = LenderContextResolver.normalizeLenderId(application.getLenderId());

        ExceptionRequest entity = new ExceptionRequest();
        entity.setExceptionId(UUID.randomUUID().toString());
        entity.setApplicationId(applicationId);
        entity.setDossierVersion(targetVersion);
        entity.setLenderId(appLenderId);
        entity.setExceptionType(normalizedType);
        entity.setJustification(request.justification().trim());
        entity.setStatus("PENDING_APPROVAL");
        entity.setMakerUserId(actor.getName());
        entity.setMakerRole(makerRole);
        entity.setMakerSubmittedAt(now);
        entity.setExpiresAt(now.plus(Duration.ofDays(DEFAULT_EXPIRY_DAYS)));
        entity.setSnapshotSha256(snapshotSha256);
        exceptionRepository.saveAndFlush(entity);

        String camundaVar = "reviewAction=ESCALATED";
        publishCamundaVariablesIfActive(applicationId, targetVersion, Map.of(
                "reviewAction", "ESCALATED",
                "exceptionId", entity.getExceptionId()
        ));

        DossierDecisionHistory history = new DossierDecisionHistory();
        history.setDecisionId(UUID.randomUUID().toString());
        history.setApplicationId(applicationId);
        history.setDossierVersion(targetVersion);
        history.setLenderId(appLenderId);
        history.setDecisionType("EXCEPTION_REQUESTED");
        history.setActorId(actor.getName());
        history.setActorRole(makerRole);
        history.setReasonCode(entity.getExceptionType());
        history.setComment(entity.getJustification());
        history.setSnapshotSha256(snapshotSha256);
        history.setCamundaVariableSent(camundaVar);
        history.setCreatedAt(now);
        decisionHistoryRepository.save(history);

        AuditLog audit = new AuditLog();
        audit.setAuditLogId(UUID.randomUUID().toString());
        audit.setAction("EXCEPTION_REQUESTED");
        audit.setDetails(truncate("Maker " + actor.getName() + " escalated exception [" + entity.getExceptionType()
                + "] on version " + targetVersion + " (expiresAt=" + entity.getExpiresAt() + ")", AUDIT_DETAILS_MAX_LENGTH));
        audit.setCreatedAt(now);
        audit.setApplication(application);
        auditLogRepository.save(audit);

        return toDto(entity, camundaVar);
    }

    @Transactional
    public ExceptionRequestDto decideException(
            String applicationId,
            String exceptionId,
            DecideExceptionRequest request,
            Authentication actor
    ) {
        requireCheckerRole(actor);
        if (request == null) {
            throw new IllegalArgumentException("Exception decision body must not be null");
        }
        Application application = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(actor, application.getLenderId());

        ExceptionRequest entity = exceptionRepository.findByExceptionIdAndApplicationId(exceptionId, applicationId)
                .orElseThrow(() -> new ConfirmException(HttpStatus.NOT_FOUND, "EXCEPTION_NOT_FOUND",
                        "Exception request not found", "No exception request found with id " + exceptionId));

        if (!LenderContextResolver.sameLender(application.getLenderId(), entity.getLenderId())) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "CROSS_LENDER_ACCESS_DENIED",
                    "Cross-lender access to this exception request is forbidden"
            );
        }

        if (!"PENDING_APPROVAL".equals(entity.getStatus())) {
            throw new ConfirmException(HttpStatus.CONFLICT, "EXCEPTION_ALREADY_DECIDED",
                    "Exception already decided", "This exception request has already been resolved");
        }

        Instant now = Instant.now();
        if (entity.getExpiresAt() != null && entity.getExpiresAt().isBefore(now)) {
            entity.setStatus("EXPIRED");
            exceptionRepository.saveAndFlush(entity);
            throw new ConfirmException(HttpStatus.CONFLICT, "EXCEPTION_EXPIRED",
                    "Exception expired", "This exception request has expired and cannot be approved");
        }

        if (entity.getMakerUserId() != null && entity.getMakerUserId().equalsIgnoreCase(actor.getName())) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "MAKER_CHECKER_SAME_USER_FORBIDDEN",
                    "The maker who created an exception request cannot approve or reject it"
            );
        }

        String normalizedDecision = normalizeDecision(request.decision());
        boolean approved = "EXCEPTION_APPROVED".equals(normalizedDecision);

        entity.setStatus(approved ? "APPROVED" : "REJECTED");
        entity.setCheckerUserId(actor.getName());
        entity.setCheckerRole("ROLE_CHECKER");
        entity.setCheckerComment(request.comment() != null ? request.comment().trim() : null);
        entity.setCheckerDecidedAt(now);
        exceptionRepository.saveAndFlush(entity);

        if (application.getCompletenessStatus() != CompletenessStatus.STALE
                && application.getCompletenessStatus() != CompletenessStatus.READY_FOR_CREDIT_REVIEW) {
            application.setCompletenessStatus(
                    approved ? CompletenessStatus.REVIEW_NEEDED : CompletenessStatus.INCOMPLETE
            );
            applicationRepository.save(application);
        }

        String camundaVar = "exceptionAction=" + normalizedDecision;
        publishCamundaVariablesIfActive(applicationId, entity.getDossierVersion(), Map.of(
                "exceptionAction", normalizedDecision,
                "exceptionId", entity.getExceptionId()
        ));

        DossierDecisionHistory history = new DossierDecisionHistory();
        history.setDecisionId(UUID.randomUUID().toString());
        history.setApplicationId(applicationId);
        history.setDossierVersion(entity.getDossierVersion());
        history.setLenderId(LenderContextResolver.normalizeLenderId(entity.getLenderId()));
        history.setDecisionType(normalizedDecision);
        history.setActorId(actor.getName());
        history.setActorRole("ROLE_CHECKER");
        history.setReasonCode(entity.getExceptionType());
        history.setComment(entity.getCheckerComment());
        history.setSnapshotSha256(entity.getSnapshotSha256());
        history.setCamundaVariableSent(camundaVar);
        history.setCreatedAt(now);
        decisionHistoryRepository.save(history);

        AuditLog audit = new AuditLog();
        audit.setAuditLogId(UUID.randomUUID().toString());
        audit.setAction(normalizedDecision);
        audit.setDetails(truncate("Checker " + actor.getName() + " decided " + normalizedDecision
                        + " for exception " + exceptionId + " (maker=" + entity.getMakerUserId() + ")",
                AUDIT_DETAILS_MAX_LENGTH));
        audit.setCreatedAt(now);
        audit.setApplication(application);
        auditLogRepository.save(audit);

        return toDto(entity, camundaVar);
    }

    @Transactional(readOnly = true)
    public List<ExceptionRequestDto> getExceptions(String applicationId, Authentication actor) {
        requireStaffReadRole(actor);
        Application application = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(actor, application.getLenderId());

        return exceptionRepository.findByApplicationIdOrderByMakerSubmittedAtDesc(applicationId)
                .stream()
                .map(item -> toDto(item, null))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<DecisionHistoryDto> getDecisionHistory(String applicationId, Authentication actor) {
        requireStaffReadRole(actor);
        Application application = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(actor, application.getLenderId());

        return decisionHistoryRepository.findByApplicationIdOrderByCreatedAtDesc(applicationId)
                .stream()
                .map(h -> new DecisionHistoryDto(
                        h.getDecisionId(),
                        h.getApplicationId(),
                        h.getDossierVersion(),
                        h.getLenderId(),
                        h.getDecisionType(),
                        h.getActorId(),
                        h.getActorRole(),
                        h.getReasonCode(),
                        h.getComment(),
                        h.getSnapshotSha256(),
                        h.getCamundaVariableSent(),
                        h.getCreatedAt()
                ))
                .toList();
    }

    private void publishCamundaVariablesIfActive(String applicationId, int version, Map<String, Object> variables) {
        ZeebeClient client = zeebeClients != null ? zeebeClients.getIfAvailable() : null;
        if (client == null || workflowCorrelationRepository == null) {
            return;
        }
        workflowCorrelationRepository.findByApplicationIdAndDossierVersion(applicationId, version)
                .filter(c -> c.getState() == WorkflowCorrelation.State.STARTED
                        && c.getProcessInstanceKey() != null && c.getProcessInstanceKey() > 0)
                .ifPresent(correlation -> {
                    try {
                        client.newSetVariablesCommand(correlation.getProcessInstanceKey())
                                .variables(variables)
                                .send()
                                .join();
                    } catch (RuntimeException ex) {
                        log.warn("Could not push exception variables {} to Camunda processInstanceKey={}: {}",
                                variables, correlation.getProcessInstanceKey(), ex.getMessage());
                    }
                });
    }

    private static boolean isStatutoryRequirement(String normalizedType) {
        return STATUTORY_BLOCKED_TYPES.contains(normalizedType)
                || normalizedType.contains("NATIONAL_ID")
                || normalizedType.contains("CCCD")
                || normalizedType.contains("CMND")
                || normalizedType.contains("STATUTORY")
                || normalizedType.contains("LEGAL_MANDATORY");
    }

    private String normalizeDecision(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Decision must not be blank");
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if ("APPROVED".equals(upper) || "EXCEPTION_APPROVED".equals(upper)) {
            return "EXCEPTION_APPROVED";
        }
        if ("REJECTED".equals(upper) || "EXCEPTION_REJECTED".equals(upper)) {
            return "EXCEPTION_REJECTED";
        }
        throw new IllegalArgumentException("Unsupported exception decision: " + raw);
    }

    private void requireStaffReadRole(Authentication actor) {
        if (!PersistedDossierFileScope.isIdentified(actor)) {
            throw new DossierFileAccessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to access governance records"
            );
        }
        boolean allowed = PersistedDossierFileScope.hasRole(actor, "OFFICER")
                || PersistedDossierFileScope.hasRole(actor, "REVIEWER")
                || PersistedDossierFileScope.hasRole(actor, "CHECKER");
        if (!allowed) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "STAFF_ROLE_REQUIRED",
                    "Only OFFICER, REVIEWER, or CHECKER can access governance records"
            );
        }
    }

    private void requireMakerRole(Authentication actor) {
        if (!PersistedDossierFileScope.isIdentified(actor)) {
            throw new DossierFileAccessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to submit an exception request"
            );
        }
        boolean allowed = PersistedDossierFileScope.hasRole(actor, "REVIEWER")
                || PersistedDossierFileScope.hasRole(actor, "OFFICER");
        if (!allowed) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "MAKER_ROLE_REQUIRED",
                    "Only OFFICER or REVIEWER can submit an exception request"
            );
        }
    }

    private void requireCheckerRole(Authentication actor) {
        if (!PersistedDossierFileScope.isIdentified(actor)) {
            throw new DossierFileAccessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to decide an exception request"
            );
        }
        if (!PersistedDossierFileScope.hasRole(actor, "CHECKER")) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "CHECKER_ROLE_REQUIRED",
                    "Only CHECKER can approve or reject an exception request"
            );
        }
    }

    private int resolveVersionNumber(String applicationId, Integer requestedVersion) {
        if (requestedVersion != null && requestedVersion > 0) {
            return requestedVersion;
        }
        return dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .map(DossierVersion::getVersionNumber)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private ExceptionRequestDto toDto(ExceptionRequest e, String camundaVariableSent) {
        return new ExceptionRequestDto(
                e.getExceptionId(),
                e.getApplicationId(),
                e.getDossierVersion(),
                e.getLenderId(),
                e.getExceptionType(),
                e.getJustification(),
                e.getStatus(),
                e.getMakerUserId(),
                e.getMakerRole(),
                e.getMakerSubmittedAt(),
                e.getCheckerUserId(),
                e.getCheckerRole(),
                e.getCheckerComment(),
                e.getCheckerDecidedAt(),
                e.getSnapshotSha256(),
                camundaVariableSent
        );
    }
}
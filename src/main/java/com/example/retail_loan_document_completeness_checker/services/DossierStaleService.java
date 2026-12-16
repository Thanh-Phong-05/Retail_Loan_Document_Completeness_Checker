package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.DecisionHistoryItem;
import com.example.retail_loan_document_completeness_checker.dto.MarkStaleRequest;
import com.example.retail_loan_document_completeness_checker.dto.ReopenReviewRequest;
import com.example.retail_loan_document_completeness_checker.dto.StaleStatusResponse;
import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DecisionHistory;
import com.example.retail_loan_document_completeness_checker.models.DecisionType;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.models.StaleReasonCode;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DecisionHistoryRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import io.camunda.zeebe.client.ZeebeClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Điều phối luồng vô hiệu hóa trạng thái sẵn sàng (STALE), bảo toàn lịch sử quyết định
 * bất biến (chỉ đọc, đa tổ chức theo lenderId) và mở lại lượt rà soát trên Camunda 8.5.
 */
@Service
public class DossierStaleService {

    private static final Logger log = LoggerFactory.getLogger(DossierStaleService.class);

    public static final String ACTION_DOSSIER_MARKED_STALE = "DOSSIER_MARKED_STALE";
    public static final String ACTION_REVIEW_REOPENED = "REVIEW_REOPENED";
    public static final String CAMUNDA_STALE_REOPEN_MESSAGE = "MSG_DOSSIER_STALE_REOPEN";
    public static final String DMN_OUTPUT_VARIABLE = "completenessDecision";
    public static final String DEFAULT_LENDER_ID = "DEFAULT_LENDER";

    private final ApplicationRepository applicationRepository;
    private final DossierVersionRepository dossierVersionRepository;
    private final AuditLogRepository auditLogRepository;
    private final DecisionHistoryRepository decisionHistoryRepository;
    private final DossierProcessStarter processStarter;
    private final ObjectProvider<ZeebeClient> zeebeClientProvider;

    @Value("${app.camunda.enabled:false}")
    private boolean camundaEnabled;

    @Autowired
    public DossierStaleService(
            ApplicationRepository applicationRepository,
            DossierVersionRepository dossierVersionRepository,
            AuditLogRepository auditLogRepository,
            DecisionHistoryRepository decisionHistoryRepository,
            DossierProcessStarter processStarter,
            ObjectProvider<ZeebeClient> zeebeClientProvider
    ) {
        this.applicationRepository = applicationRepository;
        this.dossierVersionRepository = dossierVersionRepository;
        this.auditLogRepository = auditLogRepository;
        this.decisionHistoryRepository = decisionHistoryRepository;
        this.processStarter = processStarter;
        this.zeebeClientProvider = zeebeClientProvider;
    }

    public DossierStaleService(
            ApplicationRepository applicationRepository,
            DossierVersionRepository dossierVersionRepository,
            AuditLogRepository auditLogRepository,
            DecisionHistoryRepository decisionHistoryRepository,
            DossierProcessStarter processStarter
    ) {
        this(applicationRepository, dossierVersionRepository, auditLogRepository,
                decisionHistoryRepository, processStarter, null);
    }

    /**
     * Hàm trigger tách biệt cho luồng upload / thay thế chứng từ (FILE_ADDED_OR_REPLACED).
     * Gọi từ bên ngoài khi khách hàng/cán bộ bổ sung hoặc thay thế tệp trên hồ sơ đã chốt READY_FOR_CREDIT_REVIEW.
     */
    @Transactional
    public Optional<StaleStatusResponse> triggerFileAddedOrReplaced(
            String applicationId,
            List<String> affectedDocumentTypes,
            String reasonDetail,
            String lenderId,
            Authentication authentication
    ) {
        Application application = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        if (application.getCompletenessStatus() != CompletenessStatus.READY_FOR_CREDIT_REVIEW) {
            return Optional.empty();
        }
        String detail = (reasonDetail != null && !reasonDetail.isBlank())
                ? reasonDetail.trim()
                : "Hồ sơ có chứng từ thay thế/bổ sung mới sau khi đã chốt READY_FOR_CREDIT_REVIEW.";
        return Optional.of(markStale(
                applicationId,
                new MarkStaleRequest(
                        StaleReasonCode.FILE_ADDED_OR_REPLACED,
                        detail,
                        affectedDocumentTypes,
                        resolveActor(null, authentication, "system"),
                        lenderId
                ),
                authentication
        ));
    }

    /**
     * Hàm trigger nội bộ (trong cùng transaction khóa Application) cho luồng DossierPersistenceService.saveUpload.
     */
    @Transactional
    public void triggerFileAddedOrReplacedOnLockedApplication(
            Application application,
            int nextVersion,
            List<String> affectedDocumentTypes,
            String staleDetail,
            String lenderId,
            Instant now
    ) {
        String resolvedLenderId = resolveLenderId(lenderId);
        List<String> affectedDocs = sanitizeDocumentTypes(affectedDocumentTypes);
        String affectedCsv = joinDocumentTypes(affectedDocs);

        String previousDecisionId = ensurePreviousReadyDecisionRecorded(
                application, Math.max(1, nextVersion - 1), resolvedLenderId, now);

        DecisionHistory staleRecord = new DecisionHistory();
        staleRecord.setDecisionId(UUID.randomUUID().toString());
        staleRecord.setApplication(application);
        staleRecord.setLenderId(resolvedLenderId);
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

        AuditLog staleAudit = new AuditLog();
        staleAudit.setAuditLogId(UUID.randomUUID().toString());
        staleAudit.setApplication(application);
        staleAudit.setAction(ACTION_DOSSIER_MARKED_STALE);
        staleAudit.setDetails(buildStaleAuditDetails(
                application.getApplicationId(), nextVersion, CompletenessStatus.READY_FOR_CREDIT_REVIEW,
                StaleReasonCode.FILE_ADDED_OR_REPLACED, affectedCsv, "system", staleDetail, now));
        staleAudit.setCreatedAt(now);
        auditLogRepository.save(staleAudit);

        publishCamundaStaleReopenMessageSafely(
                application.getApplicationId(), nextVersion, StaleReasonCode.FILE_ADDED_OR_REPLACED,
                affectedDocs, resolvedLenderId);
    }

    /**
     * (1) Tiếp nhận 1 trong 5 sự kiện thay đổi kèm mã nguyên nhân;
     * (2) Bảo toàn bản ghi quyết định READY cũ ở chế độ chỉ đọc trong DecisionHistory (SNAPSHOT_VERIFIED);
     * (3) Chuyển trạng thái hiện tại sang STALE, khóa nút bàn giao cũ và phát message MSG_DOSSIER_STALE_REOPEN / tạo lại tác vụ trên Camunda 8.5.
     */
    @Transactional
    public StaleStatusResponse markStale(
            String applicationId,
            MarkStaleRequest request,
            Authentication authentication
    ) {
        if (request == null || request.staleReasonCode() == null) {
            throw new ConfirmException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_STALE_REASON",
                    "Invalid stale reason",
                    "staleReasonCode must be one of the 5 standardized STALE reason codes"
            );
        }

        Application application = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));

        DossierVersion latestVersion = dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));

        CompletenessStatus previousStatus = application.getCompletenessStatus();
        if (previousStatus == CompletenessStatus.STALE) {
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "DOSSIER_ALREADY_STALE",
                    "Dossier is already STALE",
                    "Hồ sơ đã ở trạng thái STALE và đang chờ mở lại rà soát."
            );
        }
        if (previousStatus != CompletenessStatus.READY_FOR_CREDIT_REVIEW) {
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "DOSSIER_NOT_READY_FOR_STALE",
                    "Dossier is not READY_FOR_CREDIT_REVIEW",
                    "Chỉ hồ sơ đang ở trạng thái READY_FOR_CREDIT_REVIEW mới bị vô hiệu hóa sang STALE."
            );
        }

        Instant now = Instant.now();
        String actor = resolveActor(request.triggeredBy(), authentication, "system");
        String resolvedLenderId = resolveLenderId(request.lenderId());
        List<String> affectedDocs = sanitizeDocumentTypes(request.affectedDocumentTypes());
        String affectedCsv = joinDocumentTypes(affectedDocs);
        String detail = (request.reasonDetail() != null && !request.reasonDetail().isBlank())
                ? request.reasonDetail().trim()
                : request.staleReasonCode().getDisplayLabel();

        String previousDecisionId = ensurePreviousReadyDecisionRecorded(
                application, latestVersion.getVersionNumber(), resolvedLenderId, now);

        DecisionHistory staleRecord = new DecisionHistory();
        staleRecord.setDecisionId(UUID.randomUUID().toString());
        staleRecord.setApplication(application);
        staleRecord.setLenderId(resolvedLenderId);
        staleRecord.setDossierVersion(latestVersion.getVersionNumber());
        staleRecord.setDecisionType(DecisionType.MARKED_STALE);
        staleRecord.setDecisionStatus(CompletenessStatus.STALE);
        staleRecord.setDecidedBy(actor);
        staleRecord.setReviewerName(actor);
        staleRecord.setStaleReasonCode(request.staleReasonCode());
        staleRecord.setAffectedDocumentTypes(affectedCsv);
        staleRecord.setNote(detail);
        staleRecord.setPreviousDecisionId(previousDecisionId);
        staleRecord.setDecidedAt(now);
        decisionHistoryRepository.saveAndFlush(staleRecord);

        application.setCompletenessStatus(CompletenessStatus.STALE);
        application.setStaleReasonCode(request.staleReasonCode());
        application.setStaleReasonDetail(detail);
        application.setStaleAt(now);
        application.setAffectedDocumentTypes(affectedCsv);
        application.setReopenRequiredConfirmation(true);
        applicationRepository.saveAndFlush(application);

        AuditLog audit = new AuditLog();
        audit.setAuditLogId(UUID.randomUUID().toString());
        audit.setApplication(application);
        audit.setAction(ACTION_DOSSIER_MARKED_STALE);
        audit.setDetails(buildStaleAuditDetails(
                applicationId, latestVersion.getVersionNumber(), previousStatus,
                request.staleReasonCode(), affectedCsv, actor, detail, now));
        audit.setCreatedAt(now);
        auditLogRepository.saveAndFlush(audit);

        boolean camundaReopenTriggered = publishCamundaStaleReopenMessageSafely(
                applicationId, latestVersion.getVersionNumber(), request.staleReasonCode(),
                affectedDocs, resolvedLenderId)
                || triggerCamundaReopenSafely(applicationId, latestVersion.getVersionNumber());

        return new StaleStatusResponse(
                applicationId,
                latestVersion.getVersionNumber(),
                previousStatus,
                CompletenessStatus.STALE,
                request.staleReasonCode(),
                request.staleReasonCode().getDisplayLabel(),
                detail,
                now,
                affectedDocs,
                true,
                true,
                camundaReopenTriggered,
                audit.getAuditLogId(),
                getDecisionHistory(applicationId)
        );
    }

    /**
     * Cán bộ xác nhận đã rà soát phần chứng từ bị ảnh hưởng sau sự kiện STALE để mở lại lượt kiểm tra (REVIEW_NEEDED).
     */
    @Transactional
    public StaleStatusResponse reopenReview(
            String applicationId,
            ReopenReviewRequest request,
            Authentication authentication
    ) {
        if (request == null || !Boolean.TRUE.equals(request.affectedSectionConfirmed())) {
            throw new ConfirmException(
                    HttpStatus.BAD_REQUEST,
                    "AFFECTED_SECTION_CONFIRMATION_REQUIRED",
                    "Affected section confirmation required",
                    "Cán bộ bắt buộc xác nhận đã rà soát phần hồ sơ/chứng từ bị ảnh hưởng trước khi mở lại."
            );
        }

        Application application = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));

        DossierVersion latestVersion = dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));

        CompletenessStatus previousStatus = application.getCompletenessStatus();
        if (previousStatus != CompletenessStatus.STALE) {
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "DOSSIER_NOT_STALE",
                    "Dossier is not in STALE state",
                    "Chỉ có thể mở lại rà soát cho hồ sơ đang ở trạng thái STALE."
            );
        }

        Instant now = Instant.now();
        String actor = resolveActor(null, authentication, "reviewer");
        String reviewerName = (request.reviewerName() != null && !request.reviewerName().isBlank())
                ? request.reviewerName().trim()
                : actor;
        String resolvedLenderId = resolveLenderId(request.lenderId());
        StaleReasonCode originalReason = application.getStaleReasonCode();
        List<String> affectedDocs = request.verifiedDocumentTypes() != null && !request.verifiedDocumentTypes().isEmpty()
                ? sanitizeDocumentTypes(request.verifiedDocumentTypes())
                : parseDocumentTypes(application.getAffectedDocumentTypes());
        String note = (request.note() != null && !request.note().isBlank())
                ? request.note().trim()
                : "Cán bộ đã xác nhận kiểm tra lại phần bị ảnh hưởng và mở lại lượt rà soát.";

        Optional<DecisionHistory> lastStale = decisionHistoryRepository
                .findFirstByApplicationApplicationIdAndDecisionStatusOrderByDecidedAtDesc(
                        applicationId, CompletenessStatus.STALE);

        DecisionHistory reopenRecord = new DecisionHistory();
        reopenRecord.setDecisionId(UUID.randomUUID().toString());
        reopenRecord.setApplication(application);
        reopenRecord.setLenderId(resolvedLenderId);
        reopenRecord.setDossierVersion(latestVersion.getVersionNumber());
        reopenRecord.setDecisionType(DecisionType.REOPENED);
        reopenRecord.setDecisionStatus(CompletenessStatus.REVIEW_NEEDED);
        reopenRecord.setDecidedBy(actor);
        reopenRecord.setReviewerName(reviewerName);
        reopenRecord.setStaleReasonCode(originalReason);
        reopenRecord.setAffectedDocumentTypes(joinDocumentTypes(affectedDocs));
        reopenRecord.setNote(note);
        reopenRecord.setPreviousDecisionId(lastStale.map(DecisionHistory::getDecisionId).orElse(null));
        reopenRecord.setDecidedAt(now);
        decisionHistoryRepository.saveAndFlush(reopenRecord);

        application.setCompletenessStatus(CompletenessStatus.REVIEW_NEEDED);
        application.setReopenRequiredConfirmation(false);
        applicationRepository.saveAndFlush(application);

        AuditLog audit = new AuditLog();
        audit.setAuditLogId(UUID.randomUUID().toString());
        audit.setApplication(application);
        audit.setAction(ACTION_REVIEW_REOPENED);
        String rawDetails = "applicationId=" + applicationId
                + " | version=" + latestVersion.getVersionNumber()
                + " | before=STALE | after=REVIEW_NEEDED"
                + " | originalStaleReason=" + (originalReason != null ? originalReason.name() : "NONE")
                + " | verifiedDocs=" + (affectedDocs.isEmpty() ? "ALL" : String.join(",", affectedDocs))
                + " | reviewer=" + reviewerName
                + " | note=" + note;
        audit.setDetails(rawDetails.length() <= 1000 ? rawDetails : rawDetails.substring(0, 1000));
        audit.setCreatedAt(now);
        auditLogRepository.saveAndFlush(audit);

        return new StaleStatusResponse(
                applicationId,
                latestVersion.getVersionNumber(),
                previousStatus,
                CompletenessStatus.REVIEW_NEEDED,
                originalReason,
                originalReason != null ? originalReason.getDisplayLabel() : null,
                application.getStaleReasonDetail(),
                application.getStaleAt(),
                affectedDocs,
                false,
                false,
                false,
                audit.getAuditLogId(),
                getDecisionHistory(applicationId)
        );
    }

    /**
     * Trả về lịch sử quyết định bất biến (chỉ đọc) của hồ sơ, sắp xếp mới nhất lên đầu.
     */
    @Transactional(readOnly = true)
    public List<DecisionHistoryItem> getDecisionHistory(String applicationId) {
        return getDecisionHistory(applicationId, null);
    }

    @Transactional(readOnly = true)
    public List<DecisionHistoryItem> getDecisionHistory(String applicationId, String lenderId) {
        if (!applicationRepository.existsById(applicationId)) {
            throw new DossierNotFoundException(applicationId);
        }
        List<DecisionHistory> rows = (lenderId == null || lenderId.isBlank())
                ? decisionHistoryRepository.findByApplicationApplicationIdOrderByDecidedAtDesc(applicationId)
                : decisionHistoryRepository.findByApplicationApplicationIdAndLenderIdOrderByDecidedAtDesc(
                        applicationId, lenderId.trim());
        return rows.stream()
                .map(DossierStaleService::toHistoryItem)
                .toList();
    }

    public static DecisionHistoryItem toHistoryItem(DecisionHistory entity) {
        DecisionType resolvedType = entity.getDecisionType() != null
                ? entity.getDecisionType()
                : inferDecisionType(entity.getDecisionStatus());
        return new DecisionHistoryItem(
                entity.getDecisionId(),
                entity.getApplication() != null ? entity.getApplication().getApplicationId() : null,
                resolveLenderId(entity.getLenderId()),
                entity.getDossierVersion(),
                resolvedType,
                entity.getDecisionStatus(),
                entity.getDecidedBy(),
                entity.getReviewerName(),
                entity.getStaleReasonCode(),
                entity.getStaleReasonCode() != null ? entity.getStaleReasonCode().getDisplayLabel() : null,
                parseDocumentTypes(entity.getAffectedDocumentTypes()),
                entity.getNote(),
                entity.getPreviousDecisionId(),
                entity.getDecidedAt(),
                true
        );
    }

    public static DecisionType inferDecisionType(CompletenessStatus status) {
        if (status == CompletenessStatus.READY_FOR_CREDIT_REVIEW) {
            return DecisionType.SNAPSHOT_VERIFIED;
        }
        if (status == CompletenessStatus.STALE) {
            return DecisionType.MARKED_STALE;
        }
        return DecisionType.REOPENED;
    }

    public static String resolveLenderId(String lenderId) {
        return (lenderId == null || lenderId.isBlank()) ? DEFAULT_LENDER_ID : lenderId.trim();
    }

    public static List<String> parseDocumentTypes(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .distinct()
                .toList();
    }

    public static String joinDocumentTypes(List<String> documentTypes) {
        if (documentTypes == null || documentTypes.isEmpty()) {
            return null;
        }
        String joined = String.join(",", documentTypes);
        return joined.length() <= 300 ? joined : joined.substring(0, 300);
    }

    public static List<String> sanitizeDocumentTypes(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        return raw.stream()
                .filter(item -> item != null && !item.isBlank())
                .map(item -> item.trim().toUpperCase())
                .distinct()
                .toList();
    }

    private String ensurePreviousReadyDecisionRecorded(
            Application application,
            int versionNumber,
            String lenderId,
            Instant fallbackTime
    ) {
        Optional<DecisionHistory> existingReady = decisionHistoryRepository
                .findFirstByApplicationApplicationIdAndDecisionStatusOrderByDecidedAtDesc(
                        application.getApplicationId(),
                        CompletenessStatus.READY_FOR_CREDIT_REVIEW
                );
        if (existingReady.isPresent()) {
            return existingReady.get().getDecisionId();
        }

        DecisionHistory snapshot = new DecisionHistory();
        snapshot.setDecisionId(UUID.randomUUID().toString());
        snapshot.setApplication(application);
        snapshot.setLenderId(resolveLenderId(lenderId));
        snapshot.setDossierVersion(Math.max(1, versionNumber));
        snapshot.setDecisionType(DecisionType.SNAPSHOT_VERIFIED);
        snapshot.setDecisionStatus(CompletenessStatus.READY_FOR_CREDIT_REVIEW);
        snapshot.setDecidedBy("officer");
        snapshot.setReviewerName("Cán bộ tín dụng (bản ghi trước STALE)");
        snapshot.setNote("Bản sao bất biến của quyết định READY_FOR_CREDIT_REVIEW trước thời điểm STALE.");
        snapshot.setDecidedAt(fallbackTime.minusSeconds(1));
        decisionHistoryRepository.saveAndFlush(snapshot);
        return snapshot.getDecisionId();
    }

    private boolean publishCamundaStaleReopenMessageSafely(
            String applicationId,
            int versionNumber,
            StaleReasonCode reasonCode,
            List<String> affectedDocs,
            String lenderId
    ) {
        if (!camundaEnabled || zeebeClientProvider == null) {
            return false;
        }
        ZeebeClient client = zeebeClientProvider.getIfAvailable();
        if (client == null) {
            return false;
        }
        try {
            Map<String, Object> variables = new HashMap<>();
            variables.put("applicationId", applicationId);
            variables.put("dossierVersion", versionNumber);
            variables.put("staleReasonCode", reasonCode.name());
            variables.put("affectedDocumentTypes", affectedDocs);
            variables.put(DMN_OUTPUT_VARIABLE, CompletenessStatus.STALE.name());
            variables.put("lenderId", lenderId);

            client.newPublishMessageCommand()
                    .messageName(CAMUNDA_STALE_REOPEN_MESSAGE)
                    .correlationKey(applicationId)
                    .variables(variables)
                    .send()
                    .join();
            log.info("Published Camunda message {} for applicationId={} v{} (reason={})",
                    CAMUNDA_STALE_REOPEN_MESSAGE, applicationId, versionNumber, reasonCode);
            return true;
        } catch (RuntimeException ex) {
            log.warn("Could not publish Camunda message {} for {} v{}: {}",
                    CAMUNDA_STALE_REOPEN_MESSAGE, applicationId, versionNumber, ex.getMessage());
            return false;
        }
    }

    private boolean triggerCamundaReopenSafely(String applicationId, int versionNumber) {
        if (!camundaEnabled || processStarter == null) {
            return false;
        }
        try {
            processStarter.start(applicationId, versionNumber);
            return true;
        } catch (RuntimeException ex) {
            log.warn("Could not immediately start Camunda reopen task for {} v{}: {}",
                    applicationId, versionNumber, ex.getMessage());
            return false;
        }
    }

    private static String resolveActor(String explicitActor, Authentication authentication, String fallback) {
        if (explicitActor != null && !explicitActor.isBlank()) {
            return explicitActor.trim();
        }
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getName() != null && !authentication.getName().isBlank()) {
            return authentication.getName();
        }
        return fallback;
    }

    private static String buildStaleAuditDetails(
            String applicationId,
            int version,
            CompletenessStatus previous,
            StaleReasonCode reasonCode,
            String affectedCsv,
            String actor,
            String detail,
            Instant staleAt
    ) {
        String raw = "applicationId=" + applicationId
                + " | version=" + version
                + " | before=" + previous
                + " | after=STALE"
                + " | staleReasonCode=" + reasonCode.name()
                + " | affectedDocumentTypes=" + (affectedCsv == null ? "ALL" : affectedCsv)
                + " | triggeredBy=" + actor
                + " | staleAt=" + staleAt
                + " | detail=" + detail;
        return raw.length() <= 1000 ? raw : raw.substring(0, 1000);
    }
}

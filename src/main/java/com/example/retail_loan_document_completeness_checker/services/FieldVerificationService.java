package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.FieldVerificationItemDto;
import com.example.retail_loan_document_completeness_checker.dto.UpsertAiFieldsRequest;
import com.example.retail_loan_document_completeness_checker.dto.VerifyFieldsRequest;
import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.models.ExtractedFieldVerification;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ExtractedFieldVerificationRepository;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import com.example.retail_loan_document_completeness_checker.security.PersistedDossierFileScope;
import com.example.retail_loan_document_completeness_checker.security.PiiMaskingUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class FieldVerificationService {

    private static final Logger log = LoggerFactory.getLogger(FieldVerificationService.class);
    private static final int AUDIT_DETAILS_MAX_LENGTH = 1000;

    private final ApplicationRepository applicationRepository;
    private final DossierVersionRepository dossierVersionRepository;
    private final ExtractedFieldVerificationRepository fieldRepository;
    private final AuditLogRepository auditLogRepository;
    private final LenderContextResolver lenderContextResolver;

    public FieldVerificationService(
            ApplicationRepository applicationRepository,
            DossierVersionRepository dossierVersionRepository,
            ExtractedFieldVerificationRepository fieldRepository,
            AuditLogRepository auditLogRepository,
            LenderContextResolver lenderContextResolver
    ) {
        this.applicationRepository = applicationRepository;
        this.dossierVersionRepository = dossierVersionRepository;
        this.fieldRepository = fieldRepository;
        this.auditLogRepository = auditLogRepository;
        this.lenderContextResolver = lenderContextResolver;
    }

    public List<FieldVerificationItemDto> getFields(String applicationId, Integer versionNumber, Authentication actor) {
        requireStaffReadRole(actor);
        Application application = requireAuthorizedApplication(applicationId, actor);
        int targetVersion = resolveVersionNumber(applicationId, versionNumber);

        return fieldRepository
                .findByApplicationIdAndDossierVersionOrderByPageNumberAscFieldKeyAsc(applicationId, targetVersion)
                .stream()
                .filter(item -> LenderContextResolver.sameLender(application.getLenderId(), item.getLenderId()))
                .map(this::toDto)
                .toList();
    }

    @Transactional(noRollbackFor = {DossierFileAccessException.class, ConfirmException.class})
    public List<FieldVerificationItemDto> saveAiExtractedFields(String applicationId, UpsertAiFieldsRequest request) {
        return saveAiExtractedFieldsInternal(applicationId, request, null, false);
    }

    @Transactional(noRollbackFor = {DossierFileAccessException.class, ConfirmException.class})
    public List<FieldVerificationItemDto> saveAiExtractedFields(
            String applicationId,
            UpsertAiFieldsRequest request,
            Authentication actor
    ) {
        requireReviewerOrOfficer(actor);
        return saveAiExtractedFieldsInternal(applicationId, request, actor, true);
    }

    private List<FieldVerificationItemDto> saveAiExtractedFieldsInternal(
            String applicationId,
            UpsertAiFieldsRequest request,
            Authentication actor,
            boolean useExplicitActor
    ) {
        if (request == null || request.fields() == null || request.fields().isEmpty()) {
            throw new IllegalArgumentException("Extracted fields list must not be empty");
        }
        if (request.dossierVersion() < 0) {
            throw new IllegalArgumentException("dossierVersion must be positive");
        }

        Application application = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        if (useExplicitActor) {
            requireSameLenderWithAudit(application, actor, "Save AI fields blocked for applicationId=" + applicationId);
        } else {
            try {
                lenderContextResolver.requireSameLender(application.getLenderId());
            } catch (DossierFileAccessException ex) {
                recordSecurityAudit(application, "CROSS_LENDER_ACCESS_DENIED", actor, ex.code(),
                        "Save AI fields blocked for applicationId=" + applicationId);
                throw ex;
            }
        }

        if (application.getCompletenessStatus() == CompletenessStatus.READY_FOR_CREDIT_REVIEW) {
            recordSecurityAudit(application, "AI_FIELDS_BLOCKED_CONFIRMED", actor,
                    "DOSSIER_ALREADY_CONFIRMED_REOPEN_REQUIRED",
                    "Save AI fields blocked on confirmed dossier");
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "DOSSIER_ALREADY_CONFIRMED_REOPEN_REQUIRED",
                    "Dossier already confirmed",
                    "Cannot overwrite extracted fields on a confirmed dossier without reopening review first"
            );
        }

        if (application.getCompletenessStatus() == CompletenessStatus.STALE) {
            recordSecurityAudit(application, "AI_FIELDS_BLOCKED_STALE", actor,
                    "DOSSIER_STALE_RECONFIRM_REQUIRED",
                    "Save AI fields blocked on STALE dossier");
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "DOSSIER_STALE_RECONFIRM_REQUIRED",
                    "Dossier is STALE",
                    "Cannot overwrite extracted fields on a STALE dossier without reopening review first"
            );
        }

        int targetVersion = request.dossierVersion() > 0
                ? request.dossierVersion()
                : resolveVersionNumber(applicationId, null);

        DossierVersion version = dossierVersionRepository
                .findByApplicationApplicationIdAndVersionNumber(applicationId, targetVersion)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        ensureNotOutdatedVersion(applicationId, targetVersion);
        if (version.hasBlockedInput()) {
            throw new IllegalArgumentException("Cannot add fields to blocked intake");
        }
        for (var field : request.fields()) {
            if (field != null && field.fileId() != null && !version.getDocuments().isEmpty()
                    && version.getDocuments().stream().noneMatch(file -> field.fileId().equals(file.getFileId()))) {
                throw new IllegalArgumentException("Field source does not belong to dossier version");
            }
        }
        return persistFields(application, targetVersion, request.fields().stream().map(OcrFieldMapper::scope).toList());
    }

    // Internal only. OcrResultPersistenceService holds the application lock and validates
    // version, intake, document membership and hashes in the same transaction.
    void saveWorkerFields(Application application, int version, List<UpsertAiFieldsRequest.AiExtractedField> fields) {
        persistFields(application, version, fields);
    }

    private List<FieldVerificationItemDto> persistFields(Application application, int targetVersion,
            List<UpsertAiFieldsRequest.AiExtractedField> fields) {
        String applicationId = application.getApplicationId();
        var keys = new HashSet<String>();
        var types = new HashSet<String>();
        for (var input : fields) {
            if (input == null || input.fieldKey() == null || input.fieldKey().isBlank()) {
                throw new IllegalArgumentException("fieldKey must not be blank");
            }
            String key = input.fieldKey().trim().toLowerCase(Locale.ROOT);
            if (!keys.add(key) || key.length() > 100) {
                throw new IllegalArgumentException("Invalid or duplicate field key");
            }
            types.add(key.split("@", 2)[0]);
            if (types.size() > 20 || (input.rawValue() != null && input.rawValue().length() > 1000)
                    || (input.normalizedValue() != null && input.normalizedValue().length() > 1000)
                    || (input.confidence() != null && !(input.confidence() >= 0 && input.confidence() <= 1))) {
                throw new IllegalArgumentException("Invalid extracted field data");
            }
        }

        Instant now = Instant.now();
        String normalizedLender = LenderContextResolver.normalizeLenderId(application.getLenderId());
        List<ExtractedFieldVerification> saved = new ArrayList<>();

        for (UpsertAiFieldsRequest.AiExtractedField input : fields) {
            String fieldKey = input.fieldKey().trim();
            ExtractedFieldVerification entity = fieldRepository
                    .findByApplicationIdAndDossierVersionAndFieldKey(applicationId, targetVersion, fieldKey)
                    .orElseGet(ExtractedFieldVerification::new);

            if (entity.getFieldVerificationId() != null) {
                if (!LenderContextResolver.sameLender(normalizedLender, entity.getLenderId())
                        || !Objects.equals(entity.getFileId(), input.fileId())
                        || !Objects.equals(entity.getDocType(), input.docType())) {
                    throw new IllegalArgumentException("Field key already belongs to another source");
                }
                boolean unchanged = Objects.equals(entity.getRawValue(), input.rawValue())
                        && Objects.equals(entity.getNormalizedValue(), input.normalizedValue())
                        && Objects.equals(entity.getPageNumber(), input.pageNumber())
                        && Objects.equals(entity.getConfidence(), input.confidence());
                if (unchanged) {
                    saved.add(entity);
                    continue;
                }
                if (!"UNVERIFIED".equals(entity.getVerificationStatus())) {
                    throw new IllegalArgumentException("Cannot replace reviewed OCR evidence");
                }
            }

            if (entity.getFieldVerificationId() == null) {
                entity.setFieldVerificationId(UUID.randomUUID().toString());
            } else {
                entity.advanceRevision();
            }
            entity.setApplicationId(applicationId);
            entity.setDossierVersion(targetVersion);
            entity.setLenderId(normalizedLender);
            entity.setFileId(input.fileId());
            entity.setDocType(input.docType());
            entity.setFieldKey(fieldKey);
            entity.setFieldLabel(input.fieldLabel());
            entity.setRawValue(input.rawValue());
            entity.setNormalizedValue(input.normalizedValue());

            entity.setVerifiedValue(null);
            entity.setVerificationStatus("UNVERIFIED");
            entity.setVerifiedBy(null);
            entity.setVerifiedAt(null);

            entity.setPageNumber(input.pageNumber());
            entity.setConfidence(input.confidence());
            entity.setUpdatedAt(now);

            saved.add(fieldRepository.save(entity));
        }

        return saved.stream().map(this::toDto).toList();
    }

    @Transactional(noRollbackFor = {DossierFileAccessException.class, ConfirmException.class})
    public List<FieldVerificationItemDto> verifyFields(
            String applicationId,
            VerifyFieldsRequest request,
            Authentication actor
    ) {
        requireReviewerOrOfficer(actor);
        if (request == null || request.fields() == null || request.fields().isEmpty()) {
            throw new IllegalArgumentException("Fields decision list must not be empty");
        }

        Application application = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        requireSameLenderWithAudit(application, actor, "Verify fields blocked for applicationId=" + applicationId);

        if (application.getCompletenessStatus() == CompletenessStatus.READY_FOR_CREDIT_REVIEW) {
            recordSecurityAudit(application, "FIELD_VERIFY_BLOCKED_CONFIRMED", actor,
                    "DOSSIER_ALREADY_CONFIRMED_REOPEN_REQUIRED",
                    "Verify fields blocked on confirmed dossier");
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "DOSSIER_ALREADY_CONFIRMED_REOPEN_REQUIRED",
                    "Dossier already confirmed",
                    "Cannot modify verified fields on a confirmed dossier without reopening review first"
            );
        }

        if (application.getCompletenessStatus() == CompletenessStatus.STALE) {
            recordSecurityAudit(application, "FIELD_VERIFY_BLOCKED_STALE", actor,
                    "DOSSIER_STALE_RECONFIRM_REQUIRED",
                    "Verify fields blocked on STALE dossier");
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "DOSSIER_STALE_RECONFIRM_REQUIRED",
                    "Dossier is STALE",
                    "Cannot modify verified fields on a STALE dossier without reopening review first"
            );
        }

        int targetVersion = resolveVersionNumber(applicationId, request.dossierVersion());
        dossierVersionRepository
                .findByApplicationApplicationIdAndVersionNumber(applicationId, targetVersion)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        ensureNotOutdatedVersion(applicationId, targetVersion);

        // Pha 1: Xác thực toàn bộ trường trước khi thay đổi bất kỳ bản ghi nào
        List<PlannedFieldUpdate> planned = new ArrayList<>();
        var seen = new java.util.HashSet<String>();
        for (VerifyFieldsRequest.FieldDecision decision : request.fields()) {
            if (decision == null || decision.fieldKey() == null || decision.fieldKey().isBlank()) {
                throw new IllegalArgumentException("fieldKey must not be blank");
            }
            String key = decision.fieldKey().trim();
            ExtractedFieldVerification entity = fieldRepository
                    .findByApplicationIdAndDossierVersionAndFieldKey(applicationId, targetVersion, key)
                    .orElseThrow(() -> new IllegalArgumentException("Field key not found: " + key));

            if (!LenderContextResolver.sameLender(application.getLenderId(), entity.getLenderId())) {
                recordSecurityAudit(application, "CROSS_LENDER_ACCESS_DENIED", actor,
                        "CROSS_LENDER_ACCESS_DENIED",
                        "Cross-lender field verification blocked for fieldKey=" + key);
                throw new DossierFileAccessException(
                        HttpStatus.FORBIDDEN,
                        "CROSS_LENDER_ACCESS_DENIED",
                        "Cross-lender access to this extracted field is forbidden"
                );
            }

            if (!seen.add(entity.getFieldVerificationId())) {
                throw new IllegalArgumentException("Duplicate field in verification request");
            }
            // Both AI upserts and reviewer writes lock the application before reading these rows.
            // A legacy request without a revision can only make the initial decision.
            long expected = decision.expectedFieldRevision() == null ? 0L : decision.expectedFieldRevision();
            if (expected != entity.getFieldRevision()) {
                throw new ConfirmException(HttpStatus.CONFLICT, "VERSION_CONFLICT",
                        "Field revision changed", "Dữ liệu đã thay đổi. Hãy tải lại và kiểm tra trước khi lưu.");
            }

            String requestedStatus = decision.verificationStatus() != null && !decision.verificationStatus().isBlank()
                    ? decision.verificationStatus().trim().toUpperCase(Locale.ROOT)
                    : null;

            String finalVerifiedValue;
            if ("REJECTED".equals(requestedStatus)) {
                finalVerifiedValue = decision.verifiedValue() != null ? decision.verifiedValue().trim() : null;
            } else if ("MODIFIED".equals(requestedStatus)
                    && (decision.verifiedValue() == null || decision.verifiedValue().isBlank())) {
                throw new IllegalArgumentException(
                        "verifiedValue is required when verificationStatus is MODIFIED for key: " + key);
            } else {
                finalVerifiedValue = decision.verifiedValue() != null
                        ? decision.verifiedValue().trim()
                        : entity.getNormalizedValue();
            }

            String status = resolveVerificationStatus(requestedStatus, entity.getNormalizedValue(), finalVerifiedValue);
            if (!"REJECTED".equals(status) && (finalVerifiedValue == null || finalVerifiedValue.isBlank())) {
                throw new IllegalArgumentException(
                        "verifiedValue must not be blank for status " + status + " on key: " + key);
            }

            planned.add(new PlannedFieldUpdate(entity, finalVerifiedValue, status));
        }

        // Pha 2: Áp dụng và lưu dữ liệu
        Instant now = Instant.now();
        String verifier = actor.getName();
        List<ExtractedFieldVerification> updated = new ArrayList<>();
        for (PlannedFieldUpdate item : planned) {
            ExtractedFieldVerification entity = item.entity();
            entity.advanceRevision();
            entity.setVerifiedValue(item.finalVerifiedValue());
            entity.setVerificationStatus(item.status());
            entity.setVerifiedBy(verifier);
            entity.setVerifiedAt(now);
            entity.setUpdatedAt(now);
            updated.add(fieldRepository.save(entity));
        }

        String safeVerifier = PiiMaskingUtil.maskIdentifier(verifier);
        String safeLender = PiiMaskingUtil.maskText(LenderContextResolver.normalizeLenderId(application.getLenderId()));
        saveAudit(application, "FIELDS_3LAYER_VERIFIED",
                "Reviewer " + safeVerifier + " verified " + updated.size()
                        + " field(s) on version " + targetVersion
                        + " [lender=" + safeLender + "]",
                now);

        return updated.stream().map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public boolean isHumanVerificationComplete(String applicationId, int dossierVersion) {
        List<ExtractedFieldVerification> fields = fieldRepository
                .findByApplicationIdAndDossierVersionOrderByPageNumberAscFieldKeyAsc(applicationId, dossierVersion);
        if (fields == null || fields.isEmpty()) {
            return false;
        }
        Optional<Application> appOpt = applicationRepository.findById(applicationId);
        String appLender = appOpt.map(app -> LenderContextResolver.normalizeLenderId(app.getLenderId())).orElse(null);

        for (ExtractedFieldVerification field : fields) {
            if (field == null) {
                return false;
            }
            if (appLender != null && !LenderContextResolver.sameLender(appLender, field.getLenderId())) {
                return false;
            }
            String status = field.getVerificationStatus();
            boolean validStatus = "VERIFIED".equals(status) || "MODIFIED".equals(status);
            boolean hasValue = field.getVerifiedValue() != null && !field.getVerifiedValue().isBlank();
            boolean hasActor = field.getVerifiedBy() != null && !field.getVerifiedBy().isBlank()
                    && field.getVerifiedAt() != null;
            if (!validStatus || !hasValue || !hasActor) {
                return false;
            }
        }
        return true;
    }

    private void ensureNotOutdatedVersion(String applicationId, int targetVersion) {
        DossierVersion latest = dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .orElse(null);
        if (latest != null && targetVersion != latest.getVersionNumber()) {
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "STALE_DOSSIER_VERSION",
                    "Stale dossier version",
                    "Cannot modify extracted fields on outdated version " + targetVersion
                            + "; current version is " + latest.getVersionNumber()
            );
        }
    }

    private Application requireAuthorizedApplication(String applicationId, Authentication actor) {
        Application application = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        requireSameLenderWithAudit(application, actor, "Read extracted fields blocked for applicationId=" + applicationId);
        return application;
    }

    private void requireSameLenderWithAudit(Application application, Authentication actor, String message) {
        try {
            lenderContextResolver.requireSameLender(actor, application.getLenderId());
        } catch (DossierFileAccessException ex) {
            recordSecurityAudit(application, "CROSS_LENDER_ACCESS_DENIED", actor, ex.code(), message);
            throw ex;
        }
    }

    private void recordSecurityAudit(
            Application app,
            String action,
            Authentication actor,
            String reasonCode,
            String message
    ) {
        String safeActor = actor != null ? PiiMaskingUtil.maskIdentifier(actor.getName()) : "anonymous";
        String safeTargetLender = app != null
                ? PiiMaskingUtil.maskText(LenderContextResolver.normalizeLenderId(app.getLenderId()))
                : "UNKNOWN";
        String details = PiiMaskingUtil.maskText(
                "reason=" + reasonCode
                        + ";actor=" + safeActor
                        + ";targetLender=" + safeTargetLender
                        + ";detail=" + message
        );
        log.warn("SECURITY_AUDIT {} {}", action, details);
        if (app != null) {
            try {
                saveAudit(app, action, details, Instant.now());
            } catch (RuntimeException ex) {
                log.warn("Could not persist {} audit log for {}", action, PiiMaskingUtil.maskText(app.getApplicationId()));
            }
        }
    }

    private void saveAudit(Application app, String action, String details, Instant createdAt) {
        AuditLog audit = new AuditLog();
        audit.setAuditLogId(UUID.randomUUID().toString());
        audit.setAction(action);
        audit.setDetails(truncate(PiiMaskingUtil.maskText(details), AUDIT_DETAILS_MAX_LENGTH));
        audit.setCreatedAt(createdAt);
        audit.setApplication(app);
        auditLogRepository.save(audit);
    }

    private void requireStaffReadRole(Authentication actor) {
        if (!PersistedDossierFileScope.isIdentified(actor)) {
            throw new DossierFileAccessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to view extracted fields"
            );
        }
        boolean allowed = PersistedDossierFileScope.hasRole(actor, "REVIEWER")
                || PersistedDossierFileScope.hasRole(actor, "OFFICER")
                || PersistedDossierFileScope.hasRole(actor, "CHECKER");
        if (!allowed) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "STAFF_ROLE_REQUIRED",
                    "Only OFFICER, REVIEWER, or CHECKER can view extracted fields"
            );
        }
    }

    private void requireReviewerOrOfficer(Authentication actor) {
        if (!PersistedDossierFileScope.isIdentified(actor)) {
            throw new DossierFileAccessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to verify extracted fields"
            );
        }
        boolean allowed = PersistedDossierFileScope.hasRole(actor, "REVIEWER")
                || PersistedDossierFileScope.hasRole(actor, "OFFICER");
        if (!allowed) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "REVIEWER_ROLE_REQUIRED",
                    "Only OFFICER or REVIEWER can verify extracted fields"
            );
        }
    }

    private int resolveVersionNumber(String applicationId, Integer requestedVersion) {
        if (requestedVersion != null) {
            if (requestedVersion <= 0) {
                throw new IllegalArgumentException("dossierVersion must be positive");
            }
            return requestedVersion;
        }
        return dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .map(DossierVersion::getVersionNumber)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
    }

    private String resolveVerificationStatus(String requestedStatus, String normalizedValue, String verifiedValue) {
        if (requestedStatus != null && !requestedStatus.isBlank()) {
            String normalizedStatus = requestedStatus.trim().toUpperCase(Locale.ROOT);
            if (!List.of("VERIFIED", "MODIFIED", "REJECTED").contains(normalizedStatus)) {
                throw new IllegalArgumentException("Unsupported verificationStatus: " + requestedStatus);
            }
            return normalizedStatus;
        }
        return Objects.equals(normalizedValue, verifiedValue) ? "VERIFIED" : "MODIFIED";
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private FieldVerificationItemDto toDto(ExtractedFieldVerification e) {
        return new FieldVerificationItemDto(
                e.getFieldVerificationId(),
                e.getApplicationId(),
                e.getDossierVersion(),
                e.getLenderId(),
                e.getFileId(),
                e.getDocType(),
                e.getFieldKey(),
                e.getFieldLabel(),
                e.getRawValue(),
                e.getNormalizedValue(),
                e.getVerifiedValue(),
                e.getVerificationStatus(),
                e.getPageNumber(),
                e.getConfidence(),
                e.getVerifiedBy(),
                e.getVerifiedAt(),
                e.getFieldRevision()
        );
    }

    private record PlannedFieldUpdate(
            ExtractedFieldVerification entity,
            String finalVerifiedValue,
            String status
    ) {}
}

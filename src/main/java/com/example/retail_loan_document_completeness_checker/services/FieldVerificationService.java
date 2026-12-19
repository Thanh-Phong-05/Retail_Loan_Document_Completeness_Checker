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
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

@Service
public class FieldVerificationService {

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

    @Transactional(readOnly = true)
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

    @Transactional
    public List<FieldVerificationItemDto> saveAiExtractedFields(String applicationId, UpsertAiFieldsRequest request) {
        return saveAiExtractedFieldsInternal(applicationId, request, null, false);
    }

    @Transactional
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
            lenderContextResolver.requireSameLender(actor, application.getLenderId());
        } else {
            lenderContextResolver.requireSameLender(application.getLenderId());
        }

        if (application.getCompletenessStatus() == CompletenessStatus.READY_FOR_CREDIT_REVIEW) {
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "DOSSIER_ALREADY_CONFIRMED_REOPEN_REQUIRED",
                    "Dossier already confirmed",
                    "Cannot overwrite extracted fields on a confirmed dossier without reopening review first"
            );
        }

        int targetVersion = request.dossierVersion() > 0
                ? request.dossierVersion()
                : resolveVersionNumber(applicationId, null);

        dossierVersionRepository
                .findByApplicationApplicationIdAndVersionNumber(applicationId, targetVersion)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));

        Instant now = Instant.now();
        String normalizedLender = LenderContextResolver.normalizeLenderId(application.getLenderId());
        List<ExtractedFieldVerification> saved = new ArrayList<>();

        for (UpsertAiFieldsRequest.AiExtractedField input : request.fields()) {
            if (input == null || input.fieldKey() == null || input.fieldKey().isBlank()) {
                throw new IllegalArgumentException("fieldKey must not be blank");
            }
            String fieldKey = input.fieldKey().trim();
            ExtractedFieldVerification entity = fieldRepository
                    .findByApplicationIdAndDossierVersionAndFieldKey(applicationId, targetVersion, fieldKey)
                    .orElseGet(ExtractedFieldVerification::new);

            if (entity.getFieldVerificationId() == null) {
                entity.setFieldVerificationId(UUID.randomUUID().toString());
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

    @Transactional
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
        lenderContextResolver.requireSameLender(actor, application.getLenderId());

        if (application.getCompletenessStatus() == CompletenessStatus.READY_FOR_CREDIT_REVIEW) {
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "DOSSIER_ALREADY_CONFIRMED_REOPEN_REQUIRED",
                    "Dossier already confirmed",
                    "Cannot modify verified fields on a confirmed dossier without reopening review first"
            );
        }

        int targetVersion = resolveVersionNumber(applicationId, request.dossierVersion());
        dossierVersionRepository
                .findByApplicationApplicationIdAndVersionNumber(applicationId, targetVersion)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));

        Instant now = Instant.now();
        String verifier = actor.getName();
        List<ExtractedFieldVerification> updated = new ArrayList<>();

        for (VerifyFieldsRequest.FieldDecision decision : request.fields()) {
            if (decision == null || decision.fieldKey() == null || decision.fieldKey().isBlank()) {
                throw new IllegalArgumentException("fieldKey must not be blank");
            }
            String key = decision.fieldKey().trim();
            ExtractedFieldVerification entity = fieldRepository
                    .findByApplicationIdAndDossierVersionAndFieldKey(applicationId, targetVersion, key)
                    .orElseThrow(() -> new IllegalArgumentException("Field key not found: " + key));

            if (!LenderContextResolver.sameLender(application.getLenderId(), entity.getLenderId())) {
                throw new DossierFileAccessException(
                        HttpStatus.FORBIDDEN,
                        "CROSS_LENDER_ACCESS_DENIED",
                        "Cross-lender access to this extracted field is forbidden"
                );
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

            entity.setVerifiedValue(finalVerifiedValue);
            entity.setVerificationStatus(status);
            entity.setVerifiedBy(verifier);
            entity.setVerifiedAt(now);
            entity.setUpdatedAt(now);

            updated.add(fieldRepository.save(entity));
        }

        AuditLog log = new AuditLog();
        log.setAuditLogId(UUID.randomUUID().toString());
        log.setAction("FIELDS_3LAYER_VERIFIED");
        log.setDetails(truncate("Reviewer " + verifier + " verified " + updated.size()
                        + " field(s) on version " + targetVersion
                        + " [lender=" + LenderContextResolver.normalizeLenderId(application.getLenderId()) + "]",
                AUDIT_DETAILS_MAX_LENGTH));
        log.setCreatedAt(now);
        log.setApplication(application);
        auditLogRepository.save(log);

        return updated.stream().map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public boolean isHumanVerificationComplete(String applicationId, int dossierVersion) {
        List<ExtractedFieldVerification> fields = fieldRepository
                .findByApplicationIdAndDossierVersionOrderByPageNumberAscFieldKeyAsc(applicationId, dossierVersion);
        if (fields == null || fields.isEmpty()) {
            return false;
        }
        for (ExtractedFieldVerification field : fields) {
            String status = field.getVerificationStatus();
            boolean validStatus = "VERIFIED".equals(status) || "MODIFIED".equals(status);
            boolean hasValue = field.getVerifiedValue() != null && !field.getVerifiedValue().isBlank();
            if (!validStatus || !hasValue) {
                return false;
            }
        }
        return true;
    }

    private Application requireAuthorizedApplication(String applicationId, Authentication actor) {
        Application application = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(actor, application.getLenderId());
        return application;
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
                e.getVerifiedAt()
        );
    }
}
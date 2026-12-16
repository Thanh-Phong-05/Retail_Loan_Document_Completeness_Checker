package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.FieldVerificationItemDto;
import com.example.retail_loan_document_completeness_checker.dto.UpsertAiFieldsRequest;
import com.example.retail_loan_document_completeness_checker.dto.VerifyFieldsRequest;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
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
import java.util.Objects;
import java.util.UUID;

@Service
public class FieldVerificationService {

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
        Application application = requireAuthorizedApplication(applicationId, actor);
        int targetVersion = resolveVersionNumber(applicationId, versionNumber);

        return fieldRepository
                .findByApplicationIdAndDossierVersionOrderByPageNumberAscFieldKeyAsc(applicationId, targetVersion)
                .stream()
                .filter(item -> application.getLenderId().equalsIgnoreCase(item.getLenderId()))
                .map(this::toDto)
                .toList();
    }

    /**
     * AI OCR đẩy tối đa 15 trường bóc tách (raw_value + normalized_value).
     * Tuyệt đối KHÔNG tự động điền verified_value -> bắt buộc cán bộ người thật xác minh.
     */
    @Transactional
    public List<FieldVerificationItemDto> saveAiExtractedFields(String applicationId, UpsertAiFieldsRequest request) {
        Application application = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(application.getLenderId());

        int targetVersion = request.dossierVersion() > 0
                ? request.dossierVersion()
                : resolveVersionNumber(applicationId, null);

        dossierVersionRepository
                .findByApplicationApplicationIdAndVersionNumber(applicationId, targetVersion)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));

        Instant now = Instant.now();
        List<ExtractedFieldVerification> saved = new ArrayList<>();

        for (UpsertAiFieldsRequest.AiExtractedField input : request.fields()) {
            String fieldKey = input.fieldKey().trim();
            ExtractedFieldVerification entity = fieldRepository
                    .findByApplicationIdAndDossierVersionAndFieldKey(applicationId, targetVersion, fieldKey)
                    .orElseGet(ExtractedFieldVerification::new);

            if (entity.getFieldVerificationId() == null) {
                entity.setFieldVerificationId(UUID.randomUUID().toString());
            }
            entity.setApplicationId(applicationId);
            entity.setDossierVersion(targetVersion);
            entity.setLenderId(application.getLenderId());
            entity.setFileId(input.fileId());
            entity.setDocType(input.docType());
            entity.setFieldKey(fieldKey);
            entity.setFieldLabel(input.fieldLabel());
            entity.setRawValue(input.rawValue());
            entity.setNormalizedValue(input.normalizedValue());

            // Gỡ tự động duyệt AI: luôn đặt lớp 3 về NULL và trạng thái UNVERIFIED khi có dữ liệu AI mới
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

    /**
     * Cán bộ thẩm định (ROLE_REVIEWER / ROLE_OFFICER) xác minh hoặc chỉnh sửa lớp 3 (verified_value).
     */
    @Transactional
    public List<FieldVerificationItemDto> verifyFields(
            String applicationId,
            VerifyFieldsRequest request,
            Authentication actor
    ) {
        requireReviewerOrOfficer(actor);
        Application application = requireAuthorizedApplication(applicationId, actor);
        int targetVersion = resolveVersionNumber(applicationId, request.dossierVersion());

        Instant now = Instant.now();
        String verifier = actor.getName();
        List<ExtractedFieldVerification> updated = new ArrayList<>();

        for (VerifyFieldsRequest.FieldDecision decision : request.fields()) {
            String key = decision.fieldKey().trim();
            ExtractedFieldVerification entity = fieldRepository
                    .findByApplicationIdAndDossierVersionAndFieldKey(applicationId, targetVersion, key)
                    .orElseThrow(() -> new IllegalArgumentException("Field key not found: " + key));

            if (!application.getLenderId().equalsIgnoreCase(entity.getLenderId())) {
                throw new DossierFileAccessException(HttpStatus.FORBIDDEN, "CROSS_LENDER_ACCESS_DENIED");
            }

            String finalVerifiedValue = decision.verifiedValue() != null
                    ? decision.verifiedValue().trim()
                    : entity.getNormalizedValue();

            String status = resolveVerificationStatus(decision.verificationStatus(), entity.getNormalizedValue(), finalVerifiedValue);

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
        log.setDetails("Reviewer " + verifier + " verified " + updated.size()
                + " field(s) on version " + targetVersion + " [lender=" + application.getLenderId() + "]");
        log.setCreatedAt(now);
        log.setApplication(application);
        auditLogRepository.save(log);

        return updated.stream().map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public boolean isHumanVerificationComplete(String applicationId, int dossierVersion) {
        long total = fieldRepository.countByApplicationIdAndDossierVersion(applicationId, dossierVersion);
        if (total == 0) {
            return true;
        }
        boolean hasUnverified = fieldRepository
                .existsByApplicationIdAndDossierVersionAndVerificationStatus(applicationId, dossierVersion, "UNVERIFIED");
        boolean hasRejected = fieldRepository
                .existsByApplicationIdAndDossierVersionAndVerificationStatus(applicationId, dossierVersion, "REJECTED");
        return !hasUnverified && !hasRejected;
    }

    private Application requireAuthorizedApplication(String applicationId, Authentication actor) {
        Application application = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(actor, application.getLenderId());
        return application;
    }

    private void requireReviewerOrOfficer(Authentication actor) {
        if (!PersistedDossierFileScope.isIdentified(actor)) {
            throw new DossierFileAccessException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED");
        }
        boolean allowed = PersistedDossierFileScope.hasRole(actor, "REVIEWER")
                || PersistedDossierFileScope.hasRole(actor, "OFFICER");
        if (!allowed) {
            throw new DossierFileAccessException(HttpStatus.FORBIDDEN, "REVIEWER_ROLE_REQUIRED");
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

    private String resolveVerificationStatus(String requestedStatus, String normalizedValue, String verifiedValue) {
        if (requestedStatus != null && !requestedStatus.isBlank()) {
            String normalizedStatus = requestedStatus.trim().toUpperCase();
            if (!List.of("VERIFIED", "MODIFIED", "REJECTED").contains(normalizedStatus)) {
                throw new IllegalArgumentException("Unsupported verificationStatus: " + requestedStatus);
            }
            return normalizedStatus;
        }
        return Objects.equals(normalizedValue, verifiedValue) ? "VERIFIED" : "MODIFIED";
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
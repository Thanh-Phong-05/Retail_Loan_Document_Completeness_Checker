package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DocStatus;
import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import com.example.retail_loan_document_completeness_checker.models.DossierException;
import com.example.retail_loan_document_completeness_checker.models.DossierSnapshot;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.models.ExtractedFieldVerification;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierExceptionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierSnapshotRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ExceptionRequestRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ExtractedFieldVerificationRepository;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

@Service
@Profile("!test")
public class DatabaseConfirmReviewFactsSource implements ConfirmReviewFactsSource {

    private static final Set<String> ACCEPTED_FIELD_STATUSES = Set.of("VERIFIED", "MODIFIED");

    private final ApplicationRepository applicationRepository;
    private final DossierVersionRepository dossierVersionRepository;
    private final ObjectProvider<ExtractedFieldVerificationRepository> fieldRepositories;
    private final ObjectProvider<DossierSnapshotRepository> snapshotRepositories;
    private final ObjectProvider<ExceptionRequestRepository> exceptionRepositories;
    private final ObjectProvider<DossierExceptionRepository> dossierExceptionRepositories;

    @Autowired
    public DatabaseConfirmReviewFactsSource(
            ApplicationRepository applicationRepository,
            DossierVersionRepository dossierVersionRepository,
            ObjectProvider<ExtractedFieldVerificationRepository> fieldRepositories,
            ObjectProvider<DossierSnapshotRepository> snapshotRepositories,
            ObjectProvider<ExceptionRequestRepository> exceptionRepositories,
            ObjectProvider<DossierExceptionRepository> dossierExceptionRepositories
    ) {
        this.applicationRepository = applicationRepository;
        this.dossierVersionRepository = dossierVersionRepository;
        this.fieldRepositories = fieldRepositories;
        this.snapshotRepositories = snapshotRepositories;
        this.exceptionRepositories = exceptionRepositories;
        this.dossierExceptionRepositories = dossierExceptionRepositories;
    }

    public DatabaseConfirmReviewFactsSource(
            ApplicationRepository applicationRepository,
            DossierVersionRepository dossierVersionRepository,
            ObjectProvider<ExtractedFieldVerificationRepository> fieldRepositories,
            ObjectProvider<DossierSnapshotRepository> snapshotRepositories,
            ObjectProvider<ExceptionRequestRepository> exceptionRepositories
    ) {
        this(applicationRepository, dossierVersionRepository, fieldRepositories, snapshotRepositories, exceptionRepositories, null);
    }

    public DatabaseConfirmReviewFactsSource(
            ApplicationRepository applicationRepository,
            DossierVersionRepository dossierVersionRepository
    ) {
        this(applicationRepository, dossierVersionRepository, null, null, null, null);
    }

    @Override
    @Transactional(readOnly = true)
    public ReviewFacts read(String applicationId, long dossierVersion) {
        if (dossierVersion <= 0 || dossierVersion > Integer.MAX_VALUE) {
            return null;
        }
        Application application = applicationRepository.findById(applicationId).orElse(null);
        if (application == null) {
            return null;
        }
        DossierVersion version = dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .orElse(null);
        if (version == null || version.getVersionNumber() != dossierVersion) {
            return null;
        }

        int targetVersion = (int) dossierVersion;
        String appLender = LenderContextResolver.normalizeLenderId(application.getLenderId());
        List<DocumentFile> documents = version.getDocuments();

        boolean manifestProcessingComplete = documents != null
                && !documents.isEmpty()
                && documents.stream().allMatch(d ->
                d != null && (d.getStatus() != DocStatus.PENDING || isManuallyAccepted(d)));
        boolean noKnownSourceChange = application.getCompletenessStatus() != CompletenessStatus.STALE;

        ExtractedFieldVerificationRepository fieldRepo = fieldRepositories != null ? fieldRepositories.getIfAvailable() : null;
        List<ExtractedFieldVerification> fields = fieldRepo != null
                ? fieldRepo.findByApplicationIdAndDossierVersionOrderByPageNumberAscFieldKeyAsc(applicationId, targetVersion)
                : List.of();
        boolean criticalFieldsVerified = fieldRepo != null
                && !fields.isEmpty()
                && fields.stream().allMatch(f -> isFieldHumanVerified(f, appLender));

        DossierSnapshotRepository snapshotRepo = snapshotRepositories != null ? snapshotRepositories.getIfAvailable() : null;
        DossierSnapshot snapshotEntity = snapshotRepo != null
                ? snapshotRepo.findByApplicationIdAndDossierVersion(applicationId, targetVersion).orElse(null)
                : null;

        boolean snapshotAttested = false;
        String manifestHash = "db-manifest-" + version.getDossierVersionId();
        if (snapshotEntity != null
                && "SEALED".equalsIgnoreCase(snapshotEntity.getStatus())
                && snapshotEntity.getSnapshotSha256() != null
                && !snapshotEntity.getSnapshotSha256().isBlank()
                && LenderContextResolver.sameLender(appLender, snapshotEntity.getLenderId())
                && allFieldsMatchLender(fields, appLender)) {
            DossierSnapshotService.SnapshotComputation recomputed =
                    DossierSnapshotService.computeSnapshot(application, version, fields);
            snapshotAttested = snapshotEntity.getSnapshotSha256().equalsIgnoreCase(recomputed.snapshotSha256());
            if (snapshotAttested) {
                manifestHash = snapshotEntity.getSnapshotSha256();
            }
        }

        String contextVersion = "v" + dossierVersion;
        Instant now = Instant.now();
        Instant importTime = version.getCreatedAt() != null ? version.getCreatedAt() : now.minusSeconds(60);
        Instant asOf = now.isBefore(importTime) ? importTime : now;
        Instant validUntil = importTime.plus(Duration.ofDays(30));

        List<ConfirmEligibilityService.RequirementFact> requirements = new ArrayList<>();
        // Missing input is a known business blocker (409), even after a valid seal.
        if (!SalariedLoanChecklist.PRODUCT.equals(application.getProductType())) {
            requirements.add(missing("CONTEXT_PRODUCT_TYPE"));
        } else {
            var missingTypes = EnumSet.copyOf(SalariedLoanChecklist.REQUIRED);
            if (documents != null) {
                for (DocumentFile document : documents) {
                    if (document != null) missingTypes.remove(SalariedLoanChecklist.effectiveType(document));
                }
            }
            missingTypes.forEach(type -> requirements.add(missing(type.name())));
        }
        String applicant = application.getApplicantName();
        if (applicant == null || applicant.isBlank() || "UNKNOWN".equalsIgnoreCase(applicant.strip())) {
            requirements.add(missing("CONTEXT_APPLICANT_NAME"));
        }

        // Every submitted file still needs its own classification and reviewer decision.
        if (documents != null) {
            documents.stream()
                    .filter(Objects::nonNull)
                    .sorted(Comparator.comparing(DocumentFile::getFileId, Comparator.nullsLast(String::compareTo)))
                    .map(this::toRequirementFact)
                    .forEach(requirements::add);
        }

        boolean hasPendingException = false;
        ExceptionRequestRepository exceptionRepo = exceptionRepositories != null ? exceptionRepositories.getIfAvailable() : null;
        if (exceptionRepo != null
                && exceptionRepo.existsByApplicationIdAndDossierVersionAndStatus(applicationId, targetVersion, "PENDING_APPROVAL")) {
            hasPendingException = true;
        }

        // Đồng bộ kiểm tra thêm bảng dossier_exceptions (P2 Maker-Checker)
        DossierExceptionRepository dossierExRepo = dossierExceptionRepositories != null
                ? dossierExceptionRepositories.getIfAvailable()
                : null;
        if (dossierExRepo != null) {
            List<DossierException> legacyExceptions = dossierExRepo.findByApplicationIdOrderByCreatedAtDesc(applicationId);
            for (DossierException ex : legacyExceptions) {
                if (ex == null || ex.getDossierVersion() != targetVersion) {
                    continue;
                }
                if (ex.getStatus() == DossierException.Status.PENDING) {
                    hasPendingException = true;
                } else if (ex.getStatus() == DossierException.Status.APPROVED
                        && ex.getExpiresAt() != null
                        && ex.getExpiresAt().isBefore(now)) {
                    noKnownSourceChange = false;
                    requirements.add(new ConfirmEligibilityService.RequirementFact(
                            "EXPIRED_EXCEPTION_" + ex.getExceptionId(),
                            ConfirmEligibilityService.Applicability.APPLICABLE,
                            null,
                            ConfirmEligibilityService.EvidenceState.FAILED,
                            List.of(),
                            ConfirmEligibilityService.ExceptionState.UNRESOLVED
                    ));
                }
            }
        }

        if (hasPendingException) {
            requirements.add(new ConfirmEligibilityService.RequirementFact(
                    "EXCEPTION_APPROVAL_GATE",
                    ConfirmEligibilityService.Applicability.APPLICABLE,
                    null,
                    ConfirmEligibilityService.EvidenceState.PENDING,
                    List.of(),
                    ConfirmEligibilityService.ExceptionState.UNRESOLVED
            ));
        }

        ConfirmEligibilityService.SnapshotFacts snapshot = new ConfirmEligibilityService.SnapshotFacts(
                applicationId,
                dossierVersion,
                manifestHash,
                contextVersion,
                importTime,
                asOf,
                validUntil,
                manifestProcessingComplete,
                criticalFieldsVerified,
                snapshotAttested,
                noKnownSourceChange
        );

        ConfirmEligibilityService.ChecklistFacts checklist = new ConfirmEligibilityService.ChecklistFacts(
                applicationId,
                dossierVersion,
                manifestHash,
                contextVersion,
                "1.0",
                true,
                requirements
        );

        return new ReviewFacts(dossierVersion, snapshot, checklist);
    }

    private static boolean isFieldHumanVerified(ExtractedFieldVerification field, String appLender) {
        if (field == null || field.getVerificationStatus() == null) {
            return false;
        }
        if (!LenderContextResolver.sameLender(appLender, field.getLenderId())) {
            return false;
        }
        return ACCEPTED_FIELD_STATUSES.contains(field.getVerificationStatus().toUpperCase(Locale.ROOT))
                && field.getVerifiedBy() != null && !field.getVerifiedBy().isBlank()
                && field.getVerifiedAt() != null;
    }

    private static boolean allFieldsMatchLender(List<ExtractedFieldVerification> fields, String appLender) {
        if (fields == null) {
            return true;
        }
        return fields.stream().allMatch(f -> f != null
                && LenderContextResolver.sameLender(appLender, f.getLenderId()));
    }

    private static ConfirmEligibilityService.RequirementFact missing(String id) {
        return new ConfirmEligibilityService.RequirementFact(id, ConfirmEligibilityService.Applicability.APPLICABLE,
                null, ConfirmEligibilityService.EvidenceState.MISSING, List.of(),
                ConfirmEligibilityService.ExceptionState.NONE);
    }

    private static boolean isManuallyAccepted(DocumentFile document) {
        if (document == null) {
            return false;
        }
        DocType effectiveType = SalariedLoanChecklist.effectiveType(document);
        boolean classified = effectiveType != null && effectiveType != DocType.UNKNOWN;
        boolean reviewerAccepted = "ACCEPTED".equalsIgnoreCase(document.getReviewerDecision());
        boolean hasFileId = document.getFileId() != null && !document.getFileId().isBlank();
        return classified && reviewerAccepted && hasFileId;
    }

    private ConfirmEligibilityService.RequirementFact toRequirementFact(DocumentFile document) {
        DocType effectiveType = SalariedLoanChecklist.effectiveType(document);
        boolean classified = effectiveType != null && effectiveType != DocType.UNKNOWN;
        boolean reviewerRejected = "REJECTED".equalsIgnoreCase(document.getReviewerDecision());

        if (reviewerRejected) {
            return new ConfirmEligibilityService.RequirementFact(
                    document.getFileId(),
                    ConfirmEligibilityService.Applicability.APPLICABLE,
                    null,
                    ConfirmEligibilityService.EvidenceState.FAILED,
                    List.of(),
                    ConfirmEligibilityService.ExceptionState.NONE
            );
        }

        if (isManuallyAccepted(document)) {
            return new ConfirmEligibilityService.RequirementFact(
                    document.getFileId(),
                    ConfirmEligibilityService.Applicability.APPLICABLE,
                    null,
                    ConfirmEligibilityService.EvidenceState.ACCEPTED,
                    List.of(document.getFileId()),
                    ConfirmEligibilityService.ExceptionState.NONE
            );
        }

        ConfirmEligibilityService.EvidenceState evidenceState;
        if (document.getStatus() == DocStatus.PENDING) {
            evidenceState = ConfirmEligibilityService.EvidenceState.PENDING;
        } else if (!classified || document.getStatus() == DocStatus.VALID) {
            evidenceState = ConfirmEligibilityService.EvidenceState.UNVERIFIED;
        } else {
            evidenceState = ConfirmEligibilityService.EvidenceState.FAILED;
        }

        return new ConfirmEligibilityService.RequirementFact(
                document.getFileId(),
                ConfirmEligibilityService.Applicability.APPLICABLE,
                null,
                evidenceState,
                List.of(),
                ConfirmEligibilityService.ExceptionState.NONE
        );
    }
}

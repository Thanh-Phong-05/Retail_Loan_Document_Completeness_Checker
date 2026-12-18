package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.SnapshotSealResponse;
import com.example.retail_loan_document_completeness_checker.dto.SnapshotVerifyResponse;
import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import com.example.retail_loan_document_completeness_checker.models.DossierDecisionHistory;
import com.example.retail_loan_document_completeness_checker.models.DossierSnapshot;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.models.ExtractedFieldVerification;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierDecisionHistoryRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierSnapshotRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ExtractedFieldVerificationRepository;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import com.example.retail_loan_document_completeness_checker.security.PersistedDossierFileScope;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class DossierSnapshotService {

    private static final int AUDIT_DETAILS_MAX_LENGTH = 1000;

    private final ApplicationRepository applicationRepository;
    private final DossierVersionRepository dossierVersionRepository;
    private final ExtractedFieldVerificationRepository fieldRepository;
    private final DossierSnapshotRepository snapshotRepository;
    private final DossierDecisionHistoryRepository decisionHistoryRepository;
    private final AuditLogRepository auditLogRepository;
    private final FieldVerificationService fieldVerificationService;
    private final LenderContextResolver lenderContextResolver;

    public DossierSnapshotService(
            ApplicationRepository applicationRepository,
            DossierVersionRepository dossierVersionRepository,
            ExtractedFieldVerificationRepository fieldRepository,
            DossierSnapshotRepository snapshotRepository,
            DossierDecisionHistoryRepository decisionHistoryRepository,
            AuditLogRepository auditLogRepository,
            FieldVerificationService fieldVerificationService,
            LenderContextResolver lenderContextResolver
    ) {
        this.applicationRepository = applicationRepository;
        this.dossierVersionRepository = dossierVersionRepository;
        this.fieldRepository = fieldRepository;
        this.snapshotRepository = snapshotRepository;
        this.decisionHistoryRepository = decisionHistoryRepository;
        this.auditLogRepository = auditLogRepository;
        this.fieldVerificationService = fieldVerificationService;
        this.lenderContextResolver = lenderContextResolver;
    }

    @Transactional
    public SnapshotSealResponse sealSnapshot(String applicationId, Integer versionNumber, Authentication actor) {
        return sealSnapshot(applicationId, versionNumber, null, actor);
    }

    @Transactional
    public SnapshotSealResponse sealSnapshot(
            String applicationId,
            Integer versionNumber,
            Integer expectedVersion,
            Authentication actor
    ) {
        requireStaff(actor);
        validateVersionParameters(versionNumber, expectedVersion);

        Application application = applicationRepository.findByIdForUpdate(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(actor, application.getLenderId());

        if (application.getCompletenessStatus() == CompletenessStatus.STALE) {
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "DOSSIER_STALE_RECONFIRM_REQUIRED",
                    "Dossier is STALE",
                    "Cannot seal snapshot while dossier is STALE; reopen review and reconfirm affected items first"
            );
        }

        DossierVersion latest = dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        if (expectedVersion != null && latest.getVersionNumber() != expectedVersion) {
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "STALE_DOSSIER_VERSION",
                    "Stale dossier version",
                    "Expected dossier version " + expectedVersion + " does not match current version " + latest.getVersionNumber()
            );
        }

        DossierVersion version = resolveVersion(applicationId, versionNumber != null ? versionNumber : expectedVersion);
        if (version.getVersionNumber() != latest.getVersionNumber()) {
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "STALE_DOSSIER_VERSION",
                    "Stale dossier version",
                    "Cannot seal snapshot for outdated version " + version.getVersionNumber()
                            + "; current version is " + latest.getVersionNumber()
            );
        }

        if (version.getDocuments() == null || version.getDocuments().isEmpty()) {
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "DOSSIER_DOCUMENTS_MISSING",
                    "Dossier has no documents",
                    "Cannot seal snapshot for a dossier version without documents"
            );
        }

        int targetVersion = version.getVersionNumber();
        if (!fieldVerificationService.isHumanVerificationComplete(applicationId, targetVersion)) {
            throw new ConfirmException(
                    HttpStatus.CONFLICT,
                    "UNVERIFIED_FIELDS_REMAINING",
                    "Human field verification incomplete",
                    "All extracted fields must be verified by a reviewer (no missing/unverified/rejected fields) before sealing snapshot"
            );
        }

        List<ExtractedFieldVerification> fields = fieldRepository
                .findByApplicationIdAndDossierVersionOrderByPageNumberAscFieldKeyAsc(applicationId, targetVersion);
        String appLender = LenderContextResolver.normalizeLenderId(application.getLenderId());
        for (ExtractedFieldVerification field : fields) {
            if (!appLender.equalsIgnoreCase(LenderContextResolver.normalizeLenderId(field.getLenderId()))) {
                throw new DossierFileAccessException(
                        HttpStatus.FORBIDDEN,
                        "CROSS_LENDER_ACCESS_DENIED",
                        "Extracted field lender does not match application lender"
                );
            }
        }

        SnapshotComputation computed = computeSnapshot(application, version, fields);
        Instant now = Instant.now();

        DossierSnapshot snapshot = snapshotRepository
                .findByApplicationIdAndDossierVersion(applicationId, targetVersion)
                .orElseGet(DossierSnapshot::new);

        if (snapshot.getSnapshotId() == null) {
            snapshot.setSnapshotId(UUID.randomUUID().toString());
        }
        snapshot.setApplicationId(applicationId);
        snapshot.setDossierVersion(targetVersion);
        snapshot.setLenderId(appLender);
        snapshot.setSnapshotSha256(computed.snapshotSha256());
        snapshot.setFilesManifestSha256(computed.filesManifestSha256());
        snapshot.setFieldsManifestSha256(computed.fieldsManifestSha256());
        snapshot.setCanonicalPayload(truncate(computed.canonicalPayload(), 4000));
        snapshot.setSealedBy(actor.getName());
        snapshot.setSealedAt(now);
        snapshot.setStatus("SEALED");
        snapshotRepository.saveAndFlush(snapshot);

        String role = resolveStaffRole(actor);
        DossierDecisionHistory history = new DossierDecisionHistory();
        history.setDecisionId(UUID.randomUUID().toString());
        history.setApplicationId(applicationId);
        history.setDossierVersion(targetVersion);
        history.setLenderId(appLender);
        history.setDecisionType("SNAPSHOT_VERIFIED");
        history.setActorId(actor.getName());
        history.setActorRole(role);
        history.setReasonCode("SHA256_SEALED");
        history.setComment(truncate("Sealed dossier snapshot SHA-256=" + computed.snapshotSha256(), AUDIT_DETAILS_MAX_LENGTH));
        history.setSnapshotSha256(computed.snapshotSha256());
        history.setCreatedAt(now);
        decisionHistoryRepository.save(history);

        AuditLog audit = new AuditLog();
        audit.setAuditLogId(UUID.randomUUID().toString());
        audit.setAction("DOSSIER_SNAPSHOT_SEALED");
        audit.setDetails(truncate("Sealed version " + targetVersion + " SHA-256=" + computed.snapshotSha256(), AUDIT_DETAILS_MAX_LENGTH));
        audit.setCreatedAt(now);
        audit.setApplication(application);
        auditLogRepository.save(audit);

        return new SnapshotSealResponse(
                snapshot.getSnapshotId(),
                snapshot.getApplicationId(),
                snapshot.getDossierVersion(),
                snapshot.getLenderId(),
                snapshot.getSnapshotSha256(),
                snapshot.getFilesManifestSha256(),
                snapshot.getFieldsManifestSha256(),
                snapshot.getSealedBy(),
                snapshot.getSealedAt(),
                snapshot.getStatus()
        );
    }

    @Transactional(readOnly = true)
    public SnapshotVerifyResponse verifySnapshot(String applicationId, Integer versionNumber, Authentication actor) {
        return verifySnapshot(applicationId, versionNumber, null, actor);
    }

    @Transactional(readOnly = true)
    public SnapshotVerifyResponse verifySnapshot(
            String applicationId,
            Integer versionNumber,
            Integer expectedVersion,
            Authentication actor
    ) {
        requireStaff(actor);
        validateVersionParameters(versionNumber, expectedVersion);

        Application application = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        String appLender = LenderContextResolver.normalizeLenderId(application.getLenderId());
        lenderContextResolver.requireSameLender(actor, appLender);

        if (expectedVersion != null) {
            DossierVersion latest = dossierVersionRepository
                    .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                    .orElseThrow(() -> new DossierNotFoundException(applicationId));
            if (latest.getVersionNumber() != expectedVersion) {
                throw new ConfirmException(
                        HttpStatus.CONFLICT,
                        "STALE_DOSSIER_VERSION",
                        "Stale dossier version",
                        "Expected dossier version " + expectedVersion + " does not match current version " + latest.getVersionNumber()
                );
            }
        }

        DossierVersion version = resolveVersion(applicationId, versionNumber != null ? versionNumber : expectedVersion);
        int targetVersion = version.getVersionNumber();

        DossierSnapshot snapshot = snapshotRepository
                .findByApplicationIdAndDossierVersion(applicationId, targetVersion)
                .orElseThrow(() -> new ConfirmException(
                        HttpStatus.NOT_FOUND,
                        "SNAPSHOT_NOT_FOUND",
                        "Snapshot not found",
                        "No sealed snapshot exists for this dossier version"
                ));

        if (!appLender.equalsIgnoreCase(LenderContextResolver.normalizeLenderId(snapshot.getLenderId()))) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "CROSS_LENDER_ACCESS_DENIED",
                    "Snapshot lender does not match application lender"
            );
        }

        List<ExtractedFieldVerification> fields = fieldRepository
                .findByApplicationIdAndDossierVersionOrderByPageNumberAscFieldKeyAsc(applicationId, targetVersion);
        for (ExtractedFieldVerification field : fields) {
            if (!appLender.equalsIgnoreCase(LenderContextResolver.normalizeLenderId(field.getLenderId()))) {
                throw new DossierFileAccessException(
                        HttpStatus.FORBIDDEN,
                        "CROSS_LENDER_ACCESS_DENIED",
                        "Extracted field lender does not match application lender"
                );
            }
        }

        SnapshotComputation recomputed = computeSnapshot(application, version, fields);
        boolean valid = snapshot.getSnapshotSha256().equalsIgnoreCase(recomputed.snapshotSha256());

        return new SnapshotVerifyResponse(
                applicationId,
                targetVersion,
                appLender,
                valid,
                snapshot.getSnapshotSha256(),
                recomputed.snapshotSha256(),
                snapshot.getSealedBy(),
                snapshot.getSealedAt(),
                valid ? "Snapshot integrity verified (SHA-256 matched)"
                        : "TAMPER DETECTED: Current documents or verified fields do not match sealed SHA-256"
        );
    }

    static SnapshotComputation computeSnapshot(
            Application application,
            DossierVersion version,
            List<ExtractedFieldVerification> fields
    ) {
        List<DocumentFile> sortedDocs = (version.getDocuments() == null ? List.<DocumentFile>of() : version.getDocuments())
                .stream()
                .sorted(Comparator.comparing(DocumentFile::getFileId, Comparator.nullsLast(String::compareTo)))
                .toList();

        String filesCanonical = sortedDocs.stream()
                .map(doc -> String.join("|",
                        safe(doc.getFileId()),
                        doc.getDocType() != null ? doc.getDocType().name() : "UNKNOWN",
                        doc.getReviewerOverrideDocType() != null ? doc.getReviewerOverrideDocType().name() : "",
                        safe(doc.getReviewerDecision()),
                        safe(doc.getFileHashSha256()),
                        doc.getStatus() != null ? doc.getStatus().name() : "PENDING",
                        safe(doc.getMissingPeriod()),
                        String.valueOf(doc.getPageCount())
                ))
                .collect(Collectors.joining("\n"));

        List<ExtractedFieldVerification> sortedFields = (fields == null ? List.<ExtractedFieldVerification>of() : fields)
                .stream()
                .sorted(Comparator.comparing(ExtractedFieldVerification::getFieldKey, Comparator.nullsLast(String::compareTo)))
                .toList();

        String fieldsCanonical = sortedFields.stream()
                .map(f -> String.join("|",
                        safe(f.getFieldKey()),
                        safe(f.getFileId()),
                        safe(f.getDocType()),
                        safe(f.getRawValue()),
                        safe(f.getNormalizedValue()),
                        safe(f.getVerifiedValue()),
                        safe(f.getVerificationStatus()),
                        safe(f.getVerifiedBy())
                ))
                .collect(Collectors.joining("\n"));

        String filesHash = sha256(filesCanonical);
        String fieldsHash = sha256(fieldsCanonical);
        String masterPayload = "app=" + application.getApplicationId()
                + ";version=" + version.getVersionNumber()
                + ";lender=" + LenderContextResolver.normalizeLenderId(application.getLenderId())
                + ";filesHash=" + filesHash
                + ";fieldsHash=" + fieldsHash;
        String snapshotHash = sha256(masterPayload);

        return new SnapshotComputation(snapshotHash, filesHash, fieldsHash, masterPayload);
    }

    private void validateVersionParameters(Integer versionNumber, Integer expectedVersion) {
        if (versionNumber != null && versionNumber <= 0) {
            throw new IllegalArgumentException("version must be positive");
        }
        if (expectedVersion != null && expectedVersion <= 0) {
            throw new IllegalArgumentException("expectedVersion must be positive");
        }
        if (versionNumber != null && expectedVersion != null && !versionNumber.equals(expectedVersion)) {
            throw new IllegalArgumentException("version and expectedVersion must match when both are provided");
        }
    }

    private DossierVersion resolveVersion(String applicationId, Integer requestedVersion) {
        if (requestedVersion != null) {
            return dossierVersionRepository
                    .findByApplicationApplicationIdAndVersionNumber(applicationId, requestedVersion)
                    .orElseThrow(() -> new DossierNotFoundException(applicationId));
        }
        return dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
    }

    private void requireStaff(Authentication actor) {
        if (!PersistedDossierFileScope.isIdentified(actor)) {
            throw new DossierFileAccessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to access snapshots"
            );
        }
        boolean allowed = PersistedDossierFileScope.hasRole(actor, "REVIEWER")
                || PersistedDossierFileScope.hasRole(actor, "OFFICER")
                || PersistedDossierFileScope.hasRole(actor, "CHECKER");
        if (!allowed) {
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "STAFF_ROLE_REQUIRED",
                    "Only OFFICER, REVIEWER, or CHECKER can access snapshots"
            );
        }
    }

    private String resolveStaffRole(Authentication actor) {
        if (PersistedDossierFileScope.hasRole(actor, "CHECKER")) return "ROLE_CHECKER";
        if (PersistedDossierFileScope.hasRole(actor, "REVIEWER")) return "ROLE_REVIEWER";
        return "ROLE_OFFICER";
    }

    public static String sha256(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    record SnapshotComputation(
            String snapshotSha256,
            String filesManifestSha256,
            String fieldsManifestSha256,
            String canonicalPayload
    ) {}
}
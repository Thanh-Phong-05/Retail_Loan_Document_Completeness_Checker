package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.SnapshotSealResponse;
import com.example.retail_loan_document_completeness_checker.dto.SnapshotVerifyResponse;
import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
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
        requireStaff(actor);
        Application application = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(actor, application.getLenderId());

        DossierVersion version = resolveVersion(applicationId, versionNumber);
        int targetVersion = version.getVersionNumber();

        if (!fieldVerificationService.isHumanVerificationComplete(applicationId, targetVersion)) {
            throw new ConfirmException(HttpStatus.CONFLICT, "UNVERIFIED_FIELDS_REMAINING",
                    "Human field verification incomplete",
                    "All extracted fields must be verified or rejected by a reviewer before sealing snapshot");
        }

        SnapshotComputation computed = computeCanonicalHashes(application, version);
        Instant now = Instant.now();

        DossierSnapshot snapshot = snapshotRepository
                .findByApplicationIdAndDossierVersion(applicationId, targetVersion)
                .orElseGet(DossierSnapshot::new);

        if (snapshot.getSnapshotId() == null) {
            snapshot.setSnapshotId(UUID.randomUUID().toString());
        }
        snapshot.setApplicationId(applicationId);
        snapshot.setDossierVersion(targetVersion);
        snapshot.setLenderId(application.getLenderId());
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
        history.setLenderId(application.getLenderId());
        history.setDecisionType("SNAPSHOT_VERIFIED");
        history.setActorId(actor.getName());
        history.setActorRole(role);
        history.setReasonCode("SHA256_SEALED");
        history.setComment("Sealed dossier snapshot SHA-256=" + computed.snapshotSha256());
        history.setSnapshotSha256(computed.snapshotSha256());
        history.setCreatedAt(now);
        decisionHistoryRepository.save(history);

        AuditLog audit = new AuditLog();
        audit.setAuditLogId(UUID.randomUUID().toString());
        audit.setAction("DOSSIER_SNAPSHOT_SEALED");
        audit.setDetails("Sealed version " + targetVersion + " SHA-256=" + computed.snapshotSha256());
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
        requireStaff(actor);
        Application application = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new DossierNotFoundException(applicationId));
        lenderContextResolver.requireSameLender(actor, application.getLenderId());

        DossierVersion version = resolveVersion(applicationId, versionNumber);
        int targetVersion = version.getVersionNumber();

        DossierSnapshot snapshot = snapshotRepository
                .findByApplicationIdAndDossierVersion(applicationId, targetVersion)
                .orElseThrow(() -> new ConfirmException(HttpStatus.NOT_FOUND, "SNAPSHOT_NOT_FOUND",
                        "Snapshot not found", "No sealed snapshot exists for this dossier version"));

        SnapshotComputation recomputed = computeCanonicalHashes(application, version);
        boolean valid = snapshot.getSnapshotSha256().equalsIgnoreCase(recomputed.snapshotSha256());

        return new SnapshotVerifyResponse(
                applicationId,
                targetVersion,
                application.getLenderId(),
                valid,
                snapshot.getSnapshotSha256(),
                recomputed.snapshotSha256(),
                snapshot.getSealedBy(),
                snapshot.getSealedAt(),
                valid ? "Snapshot integrity verified (SHA-256 matched)"
                        : "TAMPER DETECTED: Current documents or verified fields do not match sealed SHA-256"
        );
    }

    private SnapshotComputation computeCanonicalHashes(Application application, DossierVersion version) {
        List<DocumentFile> sortedDocs = version.getDocuments().stream()
                .sorted(Comparator.comparing(DocumentFile::getFileId))
                .toList();

        String filesCanonical = sortedDocs.stream()
                .map(doc -> String.join("|",
                        safe(doc.getFileId()),
                        doc.getDocType() != null ? doc.getDocType().name() : "UNKNOWN",
                        safe(doc.getFileHashSha256()),
                        doc.getStatus() != null ? doc.getStatus().name() : "PENDING",
                        safe(doc.getMissingPeriod()),
                        String.valueOf(doc.getPageCount())
                ))
                .collect(Collectors.joining("\n"));

        List<ExtractedFieldVerification> sortedFields = fieldRepository
                .findByApplicationIdAndDossierVersionOrderByPageNumberAscFieldKeyAsc(
                        application.getApplicationId(), version.getVersionNumber()
                )
                .stream()
                .sorted(Comparator.comparing(ExtractedFieldVerification::getFieldKey))
                .toList();

        String fieldsCanonical = sortedFields.stream()
                .map(f -> String.join("|",
                        safe(f.getFieldKey()),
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
                + ";lender=" + application.getLenderId()
                + ";filesHash=" + filesHash
                + ";fieldsHash=" + fieldsHash;
        String snapshotHash = sha256(masterPayload);

        return new SnapshotComputation(snapshotHash, filesHash, fieldsHash, masterPayload);
    }

    private DossierVersion resolveVersion(String applicationId, Integer requestedVersion) {
        if (requestedVersion != null && requestedVersion > 0) {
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
            throw new DossierFileAccessException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED");
        }
        boolean allowed = PersistedDossierFileScope.hasRole(actor, "REVIEWER")
                || PersistedDossierFileScope.hasRole(actor, "OFFICER")
                || PersistedDossierFileScope.hasRole(actor, "CHECKER");
        if (!allowed) {
            throw new DossierFileAccessException(HttpStatus.FORBIDDEN, "STAFF_ROLE_REQUIRED");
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
        return value.length() <= max ? value : value.substring(0, max);
    }

    private record SnapshotComputation(
            String snapshotSha256,
            String filesManifestSha256,
            String fieldsManifestSha256,
            String canonicalPayload
    ) {}
}
package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.exceptions.EvidenceExportException;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import com.example.retail_loan_document_completeness_checker.models.DocStatus;
import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.example.retail_loan_document_completeness_checker.repositories.ExceptionRequestRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ConfirmOperationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierExceptionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierSnapshotRepository;
import com.example.retail_loan_document_completeness_checker.dto.SourcePage;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.security.DossierFileAuthorizationService;
import com.example.retail_loan_document_completeness_checker.security.PersistedDossierFileScope;
import com.example.retail_loan_document_completeness_checker.security.PiiMaskingUtil;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class EvidenceExportService {
    private static final Logger LOG = LoggerFactory.getLogger(EvidenceExportService.class);

    private final DossierFileAuthorizationService fileAuthorization;
    private final ApplicationRepository applications;
    private final DossierVersionRepository versions;
    private final ConfirmOperationRepository confirmations;
    private final DossierExceptionRepository exceptions;
    private final ExceptionRequestRepository requests;
    private final DossierSnapshotRepository snapshots;
    private final DossierSnapshotService snapshotService;
    private final AuditLogRepository audits;
    private final DossierPersistenceService dossiers;
    private final EvidenceArchiveWriter writer;
    private final LenderContextResolver lenders;
    private final boolean singleBankEnabled;

    EvidenceExportService(DossierFileAuthorizationService fileAuthorization, ApplicationRepository applications,
                          DossierVersionRepository versions, ConfirmOperationRepository confirmations,
                          DossierExceptionRepository exceptions, ExceptionRequestRepository requests, AuditLogRepository audits,
                          DossierSnapshotRepository snapshots, DossierSnapshotService snapshotService,
                          DossierPersistenceService dossiers, EvidenceArchiveWriter writer, LenderContextResolver lenders,
                          @Value("${app.evidence-export.single-bank-enabled:false}") boolean singleBankEnabled) {
        this.fileAuthorization = fileAuthorization;
        this.applications = applications;
        this.versions = versions;
        this.confirmations = confirmations;
        this.exceptions = exceptions;
        this.requests = requests;
        this.snapshots = snapshots;
        this.snapshotService = snapshotService;
        this.audits = audits;
        this.dossiers = dossiers;
        this.writer = writer;
        this.lenders = lenders;
        this.singleBankEnabled = singleBankEnabled;
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public Download generate(String applicationId, String versionParameter, Authentication actor) {
        requireExportAccess(actor, applicationId);
        Integer requestedVersion = parseVersion(versionParameter);
        try {
            return generateForVersion(applicationId, requestedVersion, actor);
        } catch (PessimisticLockingFailureException e) {
            throw new EvidenceExportException(HttpStatus.CONFLICT, "EVIDENCE_EXPORT_CONFLICT",
                    "The dossier is being updated. Retry the export.");
        } catch (IOException e) {
            LOG.error("Evidence ZIP generation failed", e);
            throw new EvidenceExportException(HttpStatus.INTERNAL_SERVER_ERROR, "EVIDENCE_EXPORT_FAILED",
                    "The evidence ZIP could not be generated");
        }
    }

    private void requireExportAccess(Authentication actor, String applicationId) {
        if (!PersistedDossierFileScope.isIdentified(actor)) {
            throw new EvidenceExportException(HttpStatus.UNAUTHORIZED, "EVIDENCE_EXPORT_AUTHENTICATION_REQUIRED",
                    "Sign in to export dossier evidence");
        }
        if (!PersistedDossierFileScope.hasRole(actor, "OFFICER")
                && !PersistedDossierFileScope.hasRole(actor, "REVIEWER")) {
            throw new EvidenceExportException(HttpStatus.FORBIDDEN, "EVIDENCE_EXPORT_ACCESS_DENIED",
                    "This role cannot export dossier evidence");
        }
        if (!applicationId.matches("[A-Za-z0-9_-]{1,50}")) {
            throw invalidRequest();
        }
        if (!singleBankEnabled && !lenders.hasExplicitLender(actor)) {
            throw new EvidenceExportException(HttpStatus.SERVICE_UNAVAILABLE, "EVIDENCE_EXPORT_SCOPE_UNAVAILABLE",
                    "Evidence export requires an enabled bank scope");
        }
        fileAuthorization.requireRead(actor, applicationId);
    }

    private Download generateForVersion(String applicationId, Integer requestedVersion, Authentication actor)
            throws IOException {
        var application = applications.findByIdForUpdate(applicationId)
                .filter(row -> applicationId.equals(row.getApplicationId())).orElseThrow(EvidenceExportService::notFound);
        if (!singleBankEnabled && !application.hasAssignedLender()) {
            throw new EvidenceExportException(HttpStatus.SERVICE_UNAVAILABLE, "EVIDENCE_EXPORT_SCOPE_UNAVAILABLE",
                    "The dossier has no verified lender scope");
        }
        lenders.requireSameLender(actor, application.getLenderId());
        var latest = versions.findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .orElseThrow(EvidenceExportService::notFound);
        var version = requestedVersion == null || requestedVersion == latest.getVersionNumber() ? latest
                : versions.findByApplicationApplicationIdAndVersionNumber(applicationId, requestedVersion)
                        .orElseThrow(EvidenceExportService::notFound);
        int versionNumber = version.getVersionNumber();
        boolean current = versionNumber == latest.getVersionNumber();
        dossiers.requireExportable(application, version, current);
        Instant now = Instant.now();
        String exportId = UUID.randomUUID().toString();
        String displayId = PiiMaskingUtil.maskText(applicationId);

        var metadata = new EvidenceExportSnapshot.Metadata(exportId, now, "1.3", EvidenceExportSnapshot.DISCLAIMER);
        var policy = EvidencePolicy.read(version.getEvidencePolicy(), application);
        var manifest = new EvidenceExportSnapshot.Manifest(exportId, displayId, versionNumber,
                version.getRetentionClass(), version.getDeletionOrHoldState());
        var seal = snapshots.findByApplicationIdAndDossierVersion(applicationId, versionNumber)
                .filter(s -> applicationId.equals(s.getApplicationId()) && versionNumber == s.getDossierVersion())
                .filter(s -> "SEALED".equalsIgnoreCase(s.getStatus()) && s.getSealedAt() != null)
                .filter(s -> s.getLenderId() != null && !s.getLenderId().isBlank()
                        && LenderContextResolver.sameLender(application.getLenderId(), s.getLenderId()))
                .orElse(null);
        if (seal != null && !snapshotService.verifySnapshot(applicationId, versionNumber, actor).valid()) {
            throw new EvidenceExportException(HttpStatus.CONFLICT, "EVIDENCE_SNAPSHOT_MISMATCH",
                    "The sealed snapshot does not match this dossier version.");
        }
        var scope = new EvidenceExportSnapshot.Scope(displayId, versionNumber, version.getCreatedAt(), current,
                current ? enumName(application.getCompletenessStatus()) : null,
                current ? dossiers.isReadinessStale(application) : null,
                seal == null ? null : seal.getSnapshotId(), seal == null ? null : seal.getSealedAt(),
                seal == null ? null : seal.getSnapshotSha256(), policy.version());
        var documents = version.getDocuments().stream().sorted(Comparator.comparing(DocumentFile::getFileId))
                .map(file -> document(file, displayId, policy)).toList();
        var waivers = waiversForVersion(applicationId, versionNumber,
                application.hasAssignedLender() ? application.getLenderId() : null);
        var history = EvidenceHistory.load(version, confirmations, audits);
        var confirmed = history.confirmation().map(row -> new EvidenceExportSnapshot.Confirmation(
                row.getId(), enumName(row.getState()), row.getReviewFingerprint(), row.getEvidenceValidUntil(),
                row.getUpdatedAt())).stream().toList();
        var audit = history.audit()
                .map(row -> new EvidenceExportSnapshot.AuditEvent(row.getAuditLogId(), row.getAction(), row.getCreatedAt()))
                .stream().toList();

        byte[] bytes = writer.write(new EvidenceExportSnapshot(metadata, scope, manifest, documents, waivers, confirmed, audit));
        audits.save(EvidenceHistory.exported(version, exportId, now, actor.getName(), "ZIP"));
        String filename = "Evidence_" + displayId.replace('*', 'X') + "_v" + versionNumber + ".zip";
        return new Download(filename, bytes);
    }

    private List<EvidenceExportSnapshot.Waiver> waiversForVersion(String applicationId, int version, String lender) {
        var byId = new LinkedHashMap<String, EvidenceExportSnapshot.Waiver>();
        for (var legacy : exceptions.findByApplicationIdOrderByCreatedAtDesc(applicationId)) {
            if (applicationId.equals(legacy.getApplicationId()) && legacy.getDossierVersion() == version) {
                byId.put(legacy.getExceptionId(), new EvidenceExportSnapshot.Waiver(legacy.getExceptionId(),
                        enumName(legacy.getDocType()), enumName(legacy.getStatus()), legacy.getExpiresAt(), legacy.getDecidedAt()));
            }
        }
        // Governance uses a separate store. Exclude unscoped records, identities and free-text comments.
        if (lender != null && !lender.isBlank()) {
            for (var row : requests.findByApplicationIdAndDossierVersionOrderByMakerSubmittedAtDesc(applicationId, version)) {
                if (!applicationId.equals(row.getApplicationId()) || row.getDossierVersion() != version
                        || row.getLenderId() == null || row.getLenderId().isBlank()
                        || !LenderContextResolver.sameLender(lender, row.getLenderId())) {
                    continue;
                }
                String status = switch (Objects.toString(row.getStatus(), "")) {
                    case "PENDING_APPROVAL", "APPROVED", "REJECTED", "EXPIRED" -> row.getStatus();
                    default -> "UNKNOWN";
                };
                byId.put(row.getExceptionId(), new EvidenceExportSnapshot.Waiver(row.getExceptionId(),
                        DocType.fromValue(row.getExceptionType()).name(), status,
                        row.getExpiresAt(), row.getCheckerDecidedAt()));
            }
        }
        return List.copyOf(byId.values());
    }

    private static EvidenceExportSnapshot.Document document(DocumentFile file, String displayId, EvidencePolicy policy) {
        String decision = switch (Objects.toString(file.getReviewerDecision(), "")) {
            case "ACCEPTED", "REJECTED" -> file.getReviewerDecision();
            default -> null;
        };
        return new EvidenceExportSnapshot.Document(file.getFileId(), file.getContentType(), file.getFileSize(),
                file.getFileHashSha256(), positiveValue(file.getPageCount()), positiveValue(sourcePage(file)),
                enumName(file.getDocType()), enumName(file.getStatus()), enumName(file.getReviewerOverrideDocType()),
                decision, file.getReviewedAt(), safeMissingPeriod(file),
                policy.requirementId(file.getReviewerOverrideDocType() != null ? file.getReviewerOverrideDocType() : file.getDocType()), pageLink(displayId, file),
                positiveValue(file.getPageAnchor()), file.getReviewerPageAnchor(),
                file.getReviewAuditId(), SourcePage.from(file).stream()
                        .map(page -> new EvidenceExportSnapshot.Page(page.number(), page.machineType().name(),
                                page.finding(), page.needsReview(), policy.requirementId(page.machineType()),
                                pageLink(displayId, file, page.number()))).toList());
    }

    private static int sourcePage(DocumentFile file) {
        return file.getReviewerPageAnchor() == null ? file.getPageAnchor() : file.getReviewerPageAnchor();
    }

    static String pageLink(String app, DocumentFile file) {
        return pageLink(app, file, sourcePage(file));
    }

    private static String pageLink(String app, DocumentFile file, int page) {
        if (app == null || !app.matches("[A-Za-z0-9_-]{1,50}") || file.getFileId() == null
                || !file.getFileId().matches("[A-Za-z0-9_-]{1,50}") || page < 1 || page > file.getPageCount()) {
            return null;
        }
        return "/api/v1/dossiers/" + app + "/files/" + file.getFileId() + "/content#page=" + page;
    }

    private static String safeMissingPeriod(DocumentFile file) {
        String value = file.getMissingPeriod();
        if (file.getStatus() != DocStatus.PERIOD_GAP || value == null || value.length() > 240) return null;
        return value.matches("(?:0[1-9]|1[0-2])/20[0-9]{2}(?:, (?:0[1-9]|1[0-2])/20[0-9]{2})*")
                ? value : null;
    }

    private static Integer positiveValue(int value) {
        return value > 0 ? value : null;
    }

    private static String enumName(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static Integer parseVersion(String version) {
        if (version == null) {
            return null;
        }
        try {
            int parsed = Integer.parseInt(version);
            if (parsed > 0 && version.matches("[0-9]+")) {
                return parsed;
            }
        } catch (NumberFormatException ignored) {
            // Use the same problem response for invalid and out-of-range values.
        }
        throw invalidRequest();
    }

    private static EvidenceExportException invalidRequest() {
        return new EvidenceExportException(HttpStatus.BAD_REQUEST, "INVALID_EVIDENCE_EXPORT_REQUEST",
                "Supply a valid dossier ID and a positive dossierVersion when selecting a version");
    }

    private static EvidenceExportException notFound() {
        return new EvidenceExportException(HttpStatus.NOT_FOUND, "DOSSIER_VERSION_NOT_FOUND",
                "The requested dossier or version was not found");
    }

    public record Download(String filename, byte[] bytes) {}
}

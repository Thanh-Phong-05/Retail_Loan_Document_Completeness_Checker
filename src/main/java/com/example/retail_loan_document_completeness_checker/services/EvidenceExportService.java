package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.exceptions.EvidenceExportException;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.models.ConfirmOperation;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ConfirmOperationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierExceptionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.security.DossierFileAuthorizationService;
import com.example.retail_loan_document_completeness_checker.security.PersistedDossierFileScope;
import com.example.retail_loan_document_completeness_checker.security.PiiMaskingUtil;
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
    private final AuditLogRepository audits;
    private final DossierPersistenceService dossiers;
    private final EvidenceArchiveWriter writer;
    private final boolean singleBankEnabled;

    EvidenceExportService(DossierFileAuthorizationService fileAuthorization, ApplicationRepository applications,
                          DossierVersionRepository versions, ConfirmOperationRepository confirmations,
                          DossierExceptionRepository exceptions, AuditLogRepository audits,
                          DossierPersistenceService dossiers, EvidenceArchiveWriter writer,
                          @Value("${app.evidence-export.single-bank-enabled:false}") boolean singleBankEnabled) {
        this.fileAuthorization = fileAuthorization;
        this.applications = applications;
        this.versions = versions;
        this.confirmations = confirmations;
        this.exceptions = exceptions;
        this.audits = audits;
        this.dossiers = dossiers;
        this.writer = writer;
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
        // The current staff scope is bank-wide. Shared deployments require bank-aware scope.
        if (!singleBankEnabled) {
            throw new EvidenceExportException(HttpStatus.SERVICE_UNAVAILABLE, "EVIDENCE_EXPORT_SCOPE_UNAVAILABLE",
                    "Evidence export requires an enabled bank scope");
        }
        fileAuthorization.requireRead(actor, applicationId);
    }

    private Download generateForVersion(String applicationId, Integer requestedVersion, Authentication actor)
            throws IOException {
        var application = applications.findByIdForUpdate(applicationId)
                .filter(row -> applicationId.equals(row.getApplicationId())).orElseThrow(EvidenceExportService::notFound);
        var latest = versions.findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .orElseThrow(EvidenceExportService::notFound);
        var version = requestedVersion == null || requestedVersion == latest.getVersionNumber() ? latest
                : versions.findByApplicationApplicationIdAndVersionNumber(applicationId, requestedVersion)
                        .orElseThrow(EvidenceExportService::notFound);
        int versionNumber = version.getVersionNumber();
        boolean current = versionNumber == latest.getVersionNumber();
        Instant now = Instant.now();
        String exportId = UUID.randomUUID().toString();
        String displayId = PiiMaskingUtil.maskText(applicationId);

        var metadata = new EvidenceExportSnapshot.Metadata(exportId, now, "1.0", EvidenceExportSnapshot.DISCLAIMER);
        var scope = new EvidenceExportSnapshot.Scope(displayId, versionNumber, version.getCreatedAt(), current,
                current ? enumName(application.getCompletenessStatus()) : null,
                current ? dossiers.isReadinessStale(application) : null);
        var documents = version.getDocuments().stream().sorted(Comparator.comparing(DocumentFile::getFileId))
                .map(EvidenceExportService::document).toList();
        var waivers = exceptions.findByApplicationIdOrderByCreatedAtDesc(applicationId).stream()
                .filter(waiver -> applicationId.equals(waiver.getApplicationId()) && waiver.getDossierVersion() == versionNumber)
                .map(waiver -> new EvidenceExportSnapshot.Waiver(waiver.getExceptionId(), enumName(waiver.getDocType()),
                        enumName(waiver.getStatus()), waiver.getExpiresAt(), waiver.getDecidedAt())).toList();
        var operation = confirmations.findByApplicationIdAndDossierVersion(applicationId, versionNumber)
                .filter(row -> applicationId.equals(row.getApplicationId()));
        var confirmed = operation.map(row -> new EvidenceExportSnapshot.Confirmation(row.getId(), enumName(row.getState()),
                row.getReviewFingerprint(), row.getEvidenceValidUntil(), row.getUpdatedAt())).stream().toList();
        var audit = operation.map(ConfirmOperation::getAuditLogId).flatMap(audits::findById)
                .filter(row -> applicationId.equals(row.getApplication().getApplicationId()))
                .map(row -> new EvidenceExportSnapshot.AuditEvent(row.getAuditLogId(), row.getAction(), row.getCreatedAt()))
                .stream().toList();

        byte[] bytes = writer.write(new EvidenceExportSnapshot(metadata, scope, documents, waivers, confirmed, audit));
        AuditLog exported = new AuditLog();
        exported.setAuditLogId(UUID.randomUUID().toString());
        exported.setAction("DOSSIER_EVIDENCE_EXPORTED");
        exported.setDetails("exportId=" + exportId + ";dossierVersion=" + versionNumber
                + ";actor=" + PiiMaskingUtil.maskText(actor.getName()));
        exported.setCreatedAt(now);
        exported.setApplication(application);
        audits.save(exported);
        String filename = "Evidence_" + displayId.replace('*', 'X') + "_v" + versionNumber + ".zip";
        return new Download(filename, bytes);
    }

    private static EvidenceExportSnapshot.Document document(DocumentFile file) {
        String decision = switch (Objects.toString(file.getReviewerDecision(), "")) {
            case "ACCEPTED", "REJECTED" -> file.getReviewerDecision();
            default -> null;
        };
        return new EvidenceExportSnapshot.Document(file.getFileId(), file.getContentType(), file.getFileSize(),
                file.getFileHashSha256(), positiveValue(file.getPageCount()), positiveValue(file.getPageAnchor()),
                enumName(file.getDocType()), enumName(file.getStatus()), enumName(file.getReviewerOverrideDocType()),
                decision, file.getReviewedAt());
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

package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.exceptions.EvidenceExportException;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import com.example.retail_loan_document_completeness_checker.security.PersistedDossierFileScope;
import com.example.retail_loan_document_completeness_checker.security.PiiMaskingUtil;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/** Internal integration point only. No default role grants lifecycle changes. */
@Service
public class EvidenceRetentionService {
    private final ApplicationRepository applications;
    private final DossierVersionRepository versions;
    private final AuditLogRepository audits;
    private final LenderContextResolver lenders;

    public EvidenceRetentionService(ApplicationRepository applications, DossierVersionRepository versions,
                                    AuditLogRepository audits, LenderContextResolver lenders) {
        this.applications = applications;
        this.versions = versions;
        this.audits = audits;
        this.lenders = lenders;
    }

    @Transactional
    public void apply(String applicationId, int versionNumber, String classification, String state,
                      String approvalReference, Authentication actor) {
        if (!PersistedDossierFileScope.isIdentified(actor) || !lenders.hasExplicitLender(actor)
                || actor.getAuthorities().stream().noneMatch(a -> "EVIDENCE_RETENTION_WRITE".equals(a.getAuthority()))) {
            throw denied();
        }
        if (approvalReference == null || !approvalReference.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new IllegalArgumentException("An approval reference is required");
        }
        var application = applications.findByIdForUpdate(applicationId)
                .filter(a -> applicationId.equals(a.getApplicationId()) && a.hasAssignedLender())
                .orElseThrow(EvidenceRetentionService::denied);
        lenders.requireSameLender(actor, application.getLenderId());
        var version = versions.findByApplicationApplicationIdAndVersionNumber(applicationId, versionNumber)
                .orElseThrow(EvidenceRetentionService::denied);
        String previous = version.getDeletionOrHoldState();
        if (state != null && state.equals(previous) && classification != null
                && classification.equals(version.getRetentionClass())) return;
        version.updateExportRetention(classification, state);

        AuditLog audit = new AuditLog();
        audit.setAuditLogId(UUID.randomUUID().toString());
        audit.setApplication(application);
        audit.setCreatedAt(Instant.now());
        audit.setAction("EVIDENCE_RETENTION_CHANGED");
        audit.captureRetention(version);
        audit.setDetails("dossierVersion=" + versionNumber + ";previous=" + previous + ";next=" + state
                + ";approval=" + approvalReference + ";lender=" + application.getLenderId()
                + ";actor=" + PiiMaskingUtil.maskText(actor.getName()));
        audits.save(audit);
    }

    private static EvidenceExportException denied() {
        return new EvidenceExportException(HttpStatus.FORBIDDEN, "EVIDENCE_RETENTION_DENIED",
                "Not authorized to change evidence retention");
    }
}

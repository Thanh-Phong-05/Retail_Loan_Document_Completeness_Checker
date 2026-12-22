package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.models.ConfirmOperation;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ConfirmOperationRepository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Only the confirmation links a legacy audit row unambiguously to a version. */
record EvidenceHistory(Optional<ConfirmOperation> confirmation, Optional<AuditLog> audit) {
    static EvidenceHistory load(DossierVersion version, ConfirmOperationRepository operations,
                                AuditLogRepository audits) {
        String id = version.getApplication().getApplicationId();
        var operation = operations.findByApplicationIdAndDossierVersion(id, version.getVersionNumber())
                .filter(row -> id.equals(row.getApplicationId()) && row.getDossierVersion() == version.getVersionNumber());
        var audit = operation.map(ConfirmOperation::getAuditLogId).flatMap(audits::findById)
                .filter(row -> id.equals(row.getApplication().getApplicationId()));
        return new EvidenceHistory(operation, audit);
    }

    static AuditLog exported(DossierVersion version, String exportId, Instant now, String actor, String format) {
        AuditLog log = new AuditLog();
        log.setAuditLogId(UUID.randomUUID().toString());
        log.setAction("DOSSIER_EVIDENCE_EXPORTED");
        log.setDetails("exportId=" + exportId + ";dossierVersion=" + version.getVersionNumber()
                + ";format=" + format + ";actor=" + actor);
        log.setCreatedAt(now);
        log.setApplication(version.getApplication());
        log.setExportId(exportId);
        log.captureRetention(version);
        return log;
    }
}

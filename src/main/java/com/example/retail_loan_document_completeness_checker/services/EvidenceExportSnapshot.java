package com.example.retail_loan_document_completeness_checker.services;

import java.time.Instant;
import java.util.List;

record EvidenceExportSnapshot(
        Metadata exportMetadata,
        Scope scope,
        Manifest manifest,
        List<Document> documents,
        List<Waiver> exceptions,
        List<Confirmation> confirmations,
        List<AuditEvent> auditTrail
) {
    static final String DISCLAIMER = "Biên bản ghi nhận kết quả kiểm tra tính đầy đủ hồ sơ tại thời điểm xuất. "
            + "Biên bản không xác thực giấy tờ, không phải quyết định phê duyệt tín dụng hay giải ngân.";

    record Metadata(String exportId, Instant exportedAt, String schemaVersion, String disclaimer) {}

    record Manifest(String export_id, String application_id, int dossier_version,
                    String retention_class, String deletion_or_hold_state) {}

    record Scope(String applicationId, int dossierVersion, Instant versionCreatedAt,
                 boolean currentVersion, String completenessStatus, Boolean readinessStale,
                 String snapshotId, Instant sealedAt, String snapshotSha256, String policyVersion) {
        Scope(String id, int version, Instant created, boolean current, String status, Boolean stale) {
            this(id, version, created, current, status, stale, null, null, null, null);
        }
    }

    record Document(String fileId, String contentType, long fileSizeBytes, String sha256,
                    Integer pageCount, Integer sourcePage, String machineDocType,
                    String machineStatus, String reviewerDocType, String reviewerDecision, Instant reviewedAt,
                    String missingPeriod, String requirementId, String sourcePageLink,
                    Integer machinePageAnchor, Integer reviewerPageAnchor,
                    String reviewAuditId, List<Page> pages) {}

    record Page(int number, String machineType, String finding, boolean needsReview,
                String requirementId, String sourcePageLink) {}

    record Waiver(String exceptionId, String documentType, String recordedStatus,
                  Instant expiresAt, Instant decidedAt) {}

    record Confirmation(String operationId, String state, String reviewFingerprint,
                        Instant evidenceValidUntil, Instant updatedAt) {}

    record AuditEvent(String auditLogId, String action, Instant createdAt) {}
}

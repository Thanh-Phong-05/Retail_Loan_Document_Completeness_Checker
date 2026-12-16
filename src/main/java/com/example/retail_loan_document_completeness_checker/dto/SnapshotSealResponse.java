package com.example.retail_loan_document_completeness_checker.dto;

import java.time.Instant;

public record SnapshotSealResponse(
        String snapshotId,
        String applicationId,
        int dossierVersion,
        String lenderId,
        String snapshotSha256,
        String filesManifestSha256,
        String fieldsManifestSha256,
        String sealedBy,
        Instant sealedAt,
        String status
) {
}
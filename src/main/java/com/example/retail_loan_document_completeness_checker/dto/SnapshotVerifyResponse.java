package com.example.retail_loan_document_completeness_checker.dto;

import java.time.Instant;

public record SnapshotVerifyResponse(
        String applicationId,
        int dossierVersion,
        String lenderId,
        boolean valid,
        String expectedSha256,
        String actualSha256,
        String sealedBy,
        Instant sealedAt,
        String message
) {
}
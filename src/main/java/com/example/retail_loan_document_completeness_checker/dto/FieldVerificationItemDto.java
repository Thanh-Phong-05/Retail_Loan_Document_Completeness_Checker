package com.example.retail_loan_document_completeness_checker.dto;

import java.time.Instant;

public record FieldVerificationItemDto(
        String fieldVerificationId,
        String applicationId,
        int dossierVersion,
        String lenderId,
        String fileId,
        String docType,
        String fieldKey,
        String fieldLabel,
        String rawValue,
        String normalizedValue,
        String verifiedValue,
        String verificationStatus,
        Integer pageNumber,
        Double confidence,
        String verifiedBy,
        Instant verifiedAt,
        long fieldRevision
) {
}

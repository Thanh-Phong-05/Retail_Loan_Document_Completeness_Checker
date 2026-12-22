package com.example.retail_loan_document_completeness_checker.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record ReopenReviewRequest(
        @NotNull(message = "affectedSectionConfirmed is required")
        Boolean affectedSectionConfirmed,
        @Size(max = 200, message = "reviewerName must not exceed 200 characters")
        String reviewerName,
        @Size(max = 500, message = "note must not exceed 500 characters")
        String note,
        List<String> verifiedDocumentTypes,
        @Size(max = 100, message = "lenderId must not exceed 100 characters")
        String lenderId,
        @jakarta.validation.constraints.Positive Integer expectedVersion
) {
    public ReopenReviewRequest(Boolean affectedSectionConfirmed, String reviewerName, String note,
                               List<String> verifiedDocumentTypes, String lenderId) {
        this(affectedSectionConfirmed, reviewerName, note, verifiedDocumentTypes, lenderId, null);
    }

    public ReopenReviewRequest(
            Boolean affectedSectionConfirmed,
            String reviewerName,
            String note,
            List<String> verifiedDocumentTypes
    ) {
        this(affectedSectionConfirmed, reviewerName, note, verifiedDocumentTypes, null);
    }
}

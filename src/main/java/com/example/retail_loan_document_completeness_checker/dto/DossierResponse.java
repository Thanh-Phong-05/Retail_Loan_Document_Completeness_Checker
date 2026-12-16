package com.example.retail_loan_document_completeness_checker.dto;

import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.StaleReasonCode;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record DossierResponse(
        String applicationId,
        String productType,
        String applicantName,
        LocalDate submissionDate,
        int version,
        Instant versionCreatedAt,
        CompletenessStatus completenessStatus,
        List<DocumentResponse> documents,
        StaleReasonCode staleReasonCode,
        String staleReasonDetail,
        Instant staleAt,
        List<String> affectedDocumentTypes,
        boolean reopenRequiredConfirmation,
        List<DecisionHistoryItem> decisionHistory
) {
    public DossierResponse(
            String applicationId,
            String productType,
            String applicantName,
            LocalDate submissionDate,
            int version,
            Instant versionCreatedAt,
            CompletenessStatus completenessStatus,
            List<DocumentResponse> documents
    ) {
        this(
                applicationId,
                productType,
                applicantName,
                submissionDate,
                version,
                versionCreatedAt,
                completenessStatus,
                documents,
                null,
                null,
                null,
                List.of(),
                false,
                List.of()
        );
    }
}

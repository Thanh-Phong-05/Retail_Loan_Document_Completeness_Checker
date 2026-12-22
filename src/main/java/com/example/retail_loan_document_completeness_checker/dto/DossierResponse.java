package com.example.retail_loan_document_completeness_checker.dto;

import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.StaleReasonCode;
import com.example.retail_loan_document_completeness_checker.models.IntakeInventory;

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
        String lenderId,
        boolean readinessStale,
        StaleReasonCode staleReasonCode,
        String staleReasonDetail,
        Instant staleAt,
        List<String> affectedDocumentTypes,
        boolean reopenRequiredConfirmation,
        List<DecisionHistoryItem> decisionHistory,
        IntakeInventory inventory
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
                "LENDER_DEFAULT",
                false,
                null,
                null,
                null,
                List.of(),
                false,
                List.of(),
                null
        );
    }

    public DossierResponse(
            String applicationId,
            String productType,
            String applicantName,
            LocalDate submissionDate,
            int version,
            Instant versionCreatedAt,
            CompletenessStatus completenessStatus,
            List<DocumentResponse> documents,
            String lenderId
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
                lenderId,
                false,
                null,
                null,
                null,
                List.of(),
                false,
                List.of(),
                null
        );
    }

    public DossierResponse(
            String applicationId,
            String productType,
            String applicantName,
            LocalDate submissionDate,
            int version,
            Instant versionCreatedAt,
            CompletenessStatus completenessStatus,
            List<DocumentResponse> documents,
            boolean readinessStale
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
                "LENDER_DEFAULT",
                readinessStale,
                null,
                null,
                null,
                List.of(),
                false,
                List.of(),
                null
        );
    }

    public DossierResponse(
            String applicationId,
            String productType,
            String applicantName,
            LocalDate submissionDate,
            int version,
            Instant versionCreatedAt,
            CompletenessStatus completenessStatus,
            List<DocumentResponse> documents,
            String lenderId,
            boolean readinessStale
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
                lenderId,
                readinessStale,
                null,
                null,
                null,
                List.of(),
                false,
                List.of(),
                null
        );
    }
}

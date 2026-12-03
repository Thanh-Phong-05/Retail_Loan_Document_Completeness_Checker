package com.example.retail_loan_document_completeness_checker.dto;

import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;

import java.time.Instant;
import java.util.List;

public record RequestSupplementResponse(
        String applicationId,
        CompletenessStatus previousStatus,
        CompletenessStatus completenessStatus,
        String reason,
        List<String> missingDocuments,
        String requestedBy,
        String auditLogId,
        Instant requestedAt,
        String message
) {
}
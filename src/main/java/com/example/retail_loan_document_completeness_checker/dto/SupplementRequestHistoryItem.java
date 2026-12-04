package com.example.retail_loan_document_completeness_checker.dto;

import java.time.Instant;

public record SupplementRequestHistoryItem(
        String auditLogId,
        String applicationId,
        String action,
        String reason,
        String requestedBy,
        String details,
        Instant createdAt
) {
}
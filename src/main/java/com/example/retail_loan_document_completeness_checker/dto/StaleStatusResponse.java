package com.example.retail_loan_document_completeness_checker.dto;

import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.StaleReasonCode;

import java.time.Instant;
import java.util.List;

public record StaleStatusResponse(
        String applicationId,
        int version,
        CompletenessStatus previousStatus,
        CompletenessStatus currentStatus,
        StaleReasonCode staleReasonCode,
        String staleReasonLabel,
        String staleReasonDetail,
        Instant staleAt,
        List<String> affectedDocumentTypes,
        boolean reopenRequiredConfirmation,
        boolean handoffExportLocked,
        boolean camundaReopenTriggered,
        String auditLogId,
        List<DecisionHistoryItem> decisionHistory
) {
}

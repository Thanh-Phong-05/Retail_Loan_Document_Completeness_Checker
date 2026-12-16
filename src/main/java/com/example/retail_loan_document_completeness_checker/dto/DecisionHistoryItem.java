package com.example.retail_loan_document_completeness_checker.dto;

import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DecisionType;
import com.example.retail_loan_document_completeness_checker.models.StaleReasonCode;

import java.time.Instant;
import java.util.List;

public record DecisionHistoryItem(
        String decisionId,
        String applicationId,
        String lenderId,
        int dossierVersion,
        DecisionType decisionType,
        CompletenessStatus decisionStatus,
        String decidedBy,
        String reviewerName,
        StaleReasonCode staleReasonCode,
        String staleReasonLabel,
        List<String> affectedDocumentTypes,
        String note,
        String previousDecisionId,
        Instant decidedAt,
        boolean readOnly
) {
}

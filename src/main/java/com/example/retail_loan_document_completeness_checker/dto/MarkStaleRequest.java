package com.example.retail_loan_document_completeness_checker.dto;

import com.example.retail_loan_document_completeness_checker.models.StaleReasonCode;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record MarkStaleRequest(
        @NotNull(message = "staleReasonCode is required")
        StaleReasonCode staleReasonCode,
        @Size(max = 500, message = "reasonDetail must not exceed 500 characters")
        String reasonDetail,
        List<String> affectedDocumentTypes,
        @Size(max = 200, message = "triggeredBy must not exceed 200 characters")
        String triggeredBy,
        @Size(max = 100, message = "lenderId must not exceed 100 characters")
        String lenderId
) {
    public MarkStaleRequest(
            StaleReasonCode staleReasonCode,
            String reasonDetail,
            List<String> affectedDocumentTypes,
            String triggeredBy
    ) {
        this(staleReasonCode, reasonDetail, affectedDocumentTypes, triggeredBy, null);
    }
}

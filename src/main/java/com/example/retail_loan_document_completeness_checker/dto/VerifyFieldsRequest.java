package com.example.retail_loan_document_completeness_checker.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

public record VerifyFieldsRequest(
        @Positive Integer dossierVersion,
        @NotEmpty List<@Valid FieldDecision> fields
) {
    public record FieldDecision(
            @NotBlank @Size(max = 100) String fieldKey,
            @Size(max = 1000) String verifiedValue,
            @Size(max = 30) String verificationStatus,
            @jakarta.validation.constraints.PositiveOrZero Long expectedFieldRevision
    ) {
        public FieldDecision(String key, String value, String status) {
            this(key, value, status, null);
        }
    }
}

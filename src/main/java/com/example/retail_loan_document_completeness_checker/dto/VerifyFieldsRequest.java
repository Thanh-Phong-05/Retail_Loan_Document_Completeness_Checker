package com.example.retail_loan_document_completeness_checker.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

public record VerifyFieldsRequest(
        Integer dossierVersion,
        @NotEmpty List<@Valid FieldDecision> fields
) {
    public record FieldDecision(
            @NotBlank String fieldKey,
            String verifiedValue,
            String verificationStatus
    ) {
    }
}
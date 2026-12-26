package com.example.retail_loan_document_completeness_checker.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

public record UpsertAiFieldsRequest(
        @Min(0) int dossierVersion,
        @NotEmpty @Size(max = 300) List<@Valid AiExtractedField> fields
) {
    public record AiExtractedField(
            @Size(max = 50) String fileId,
            @Size(max = 50) String docType,
            @NotBlank @Size(max = 100) String fieldKey,
            @Size(max = 200) String fieldLabel,
            @Size(max = 1000) String rawValue,
            @Size(max = 1000) String normalizedValue,
            @Positive Integer pageNumber,
            @DecimalMin("0.0") @DecimalMax("1.0") Double confidence
    ) {
    }
}
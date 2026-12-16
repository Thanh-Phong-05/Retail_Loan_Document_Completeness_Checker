package com.example.retail_loan_document_completeness_checker.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

public record UpsertAiFieldsRequest(
        int dossierVersion,
        @NotEmpty @Size(max = 15) List<@Valid AiExtractedField> fields
) {
    public record AiExtractedField(
            String fileId,
            String docType,
            @NotBlank String fieldKey,
            String fieldLabel,
            String rawValue,
            String normalizedValue,
            Integer pageNumber,
            Double confidence
    ) {
    }
}
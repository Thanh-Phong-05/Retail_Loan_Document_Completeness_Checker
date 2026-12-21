package com.example.retail_loan_document_completeness_checker.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UploadDossierRequest(
        @NotBlank
        @Size(max = 50)
        @Pattern(regexp = "[A-Za-z0-9_-]+", message = "applicationId may contain only letters, numbers, '_' and '-'")
        String applicationId,

        @NotBlank
        @Size(max = 100)
        String productType,

        @NotBlank
        @Size(max = 200)
        String applicantName,

        @Valid Declaration inventory
) {
    public UploadDossierRequest(String applicationId, String productType, String applicantName) {
        this(applicationId, productType, applicantName, null);
    }

    public record Declaration(
            @Min(1) @Max(20) int declaredCount,
            @NotNull @Size(max = 19) List<@NotNull @Valid Blocked> blocked,
            @Pattern(regexp = "[0-9a-f]{32}") String requestId
    ) {
        public Declaration(int declaredCount, List<Blocked> blocked) {
            this(declaredCount, blocked, null);
        }
    }

    public record Blocked(
            @Min(1) @Max(20) int position,
            @NotNull @Pattern(regexp = "INVALID_FORMAT|FILE_TOO_LARGE|ENCRYPTED|PDF_READ_ERROR") String reasonCode
    ) {}
}

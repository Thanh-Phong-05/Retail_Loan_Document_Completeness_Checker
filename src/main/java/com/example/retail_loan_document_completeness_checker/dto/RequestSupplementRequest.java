package com.example.retail_loan_document_completeness_checker.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public record RequestSupplementRequest(
        @NotBlank(message = "Lý do yêu cầu bổ sung không được để trống")
        @Size(max = 500, message = "Lý do yêu cầu bổ sung không được vượt quá 500 ký tự")
        String reason,
        String requestedBy,
        List<String> missingDocuments
) {
}
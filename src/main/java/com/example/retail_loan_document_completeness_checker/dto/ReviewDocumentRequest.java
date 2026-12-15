package com.example.retail_loan_document_completeness_checker.dto;

import com.example.retail_loan_document_completeness_checker.models.DocType;
import jakarta.validation.constraints.Size;

public record ReviewDocumentRequest(
        @Size(max = 30) String decision,
        DocType overrideDocType,
        @Size(max = 500) String note
) {
}


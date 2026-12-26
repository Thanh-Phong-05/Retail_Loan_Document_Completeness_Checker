package com.example.retail_loan_document_completeness_checker.dto;

import com.example.retail_loan_document_completeness_checker.models.DocStatus;
import com.example.retail_loan_document_completeness_checker.models.DocType;

import java.time.Instant;

public record DocumentResponse(
        String fileId,
        DocType docType,
        String fileName,
        String contentType,
        long fileSize,
        String fileHashSha256,
        DocStatus status,
        String reason,
        String missingPeriod,
        int pageCount,
        int pageAnchor,
        String reviewerDecision,
        DocType reviewerOverrideDocType,
        String reviewerNote,
        String reviewedBy,
        Instant reviewedAt,
        Integer reviewerPageAnchor,
        java.util.List<SourcePage> pages
) {
    public DocumentResponse(
            String fileId,
            DocType docType,
            String fileName,
            String contentType,
            long fileSize,
            String fileHashSha256,
            DocStatus status,
            String reason,
            String missingPeriod,
            int pageCount,
            int pageAnchor
    ) {
        this(fileId, docType, fileName, contentType, fileSize, fileHashSha256,
                status, reason, missingPeriod, pageCount, pageAnchor,
                null, null, null, null, null, null, java.util.List.of());
    }
}

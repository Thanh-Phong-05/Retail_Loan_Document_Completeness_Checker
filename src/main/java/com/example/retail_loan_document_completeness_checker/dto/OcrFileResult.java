
package com.example.retail_loan_document_completeness_checker.dto;

import com.fasterxml.jackson.annotation.JsonAlias;

import java.util.List;

public record OcrFileResult(
        String fileId,
        String fileName,
        String sha256,
        @JsonAlias("status")
        String fileStatus,
        String missingPeriod,
        Integer pageAnchor,
        String reason,
        List<OcrPageResult> pages,
        String error
) {
    public OcrFileResult(
            String fileId,
            String fileName,
            String sha256,
            String fileStatus,
            String missingPeriod,
            List<OcrPageResult> pages,
            String error
    ) {
        this(fileId, fileName, sha256, fileStatus, missingPeriod, null, null, pages, error);
    }
}

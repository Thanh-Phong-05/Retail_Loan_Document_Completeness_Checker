
package com.example.retail_loan_document_completeness_checker.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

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
        String error,
        List<Segment> segments
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Segment(String documentClass, Integer pageStart, Integer pageEnd, List<Field> fields) {}

    // Only human review can populate verifiedValue.
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Field(String field, Integer pageAnchor,
                        @JsonProperty("raw_value") String rawValue,
                        @JsonProperty("normalized_value") String normalizedValue,
                        Double confidence) {}

    public OcrFileResult(String fileId, String fileName, String sha256, String fileStatus,
                         String missingPeriod, Integer pageAnchor, String reason,
                         List<OcrPageResult> pages, String error) {
        this(fileId, fileName, sha256, fileStatus, missingPeriod, pageAnchor, reason, pages, error, null);
    }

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

package com.example.retail_loan_document_completeness_checker.dto;

import com.example.retail_loan_document_completeness_checker.models.*;
import java.util.HashMap;
import java.util.List;
import java.util.stream.IntStream;

/** Page inventory only. Do not expose OCR text, keywords or reviewer identities. */
public record SourcePage(int number, DocType machineType, String finding, boolean needsReview) {
    public static List<SourcePage> from(DocumentFile file) {
        var rows = new HashMap<Integer,CompletenessResult>();
        for (var row : file.getCompletenessResults()) {
            if (row.getPageAnchor() != null) rows.put(row.getPageAnchor(), row);
        }
        return IntStream.rangeClosed(1, file.getPageCount()).mapToObj(number -> {
            var row = rows.get(number);
            var type = row == null ? DocType.UNKNOWN : DocType.fromValue(row.getDocumentClass());
            String issue;
            if (row == null) issue = file.getStatus() == DocStatus.PENDING ? "PENDING" : "NO_RESULT";
            else if (row.getStatus() == DocStatus.BLURRY && type == DocType.UNKNOWN) issue = "BLURRY";
            else if (type == DocType.UNKNOWN) issue = "UNKNOWN_PAGE";
            else if (Boolean.TRUE.equals(row.getNeedsReview())) issue = "NEEDS_REVIEW";
            else issue = "CLASSIFIED";
            return new SourcePage(number, type, issue, !"CLASSIFIED".equals(issue));
        }).toList();
    }
}

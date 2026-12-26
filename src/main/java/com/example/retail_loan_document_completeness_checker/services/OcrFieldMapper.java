package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.OcrFileResult;
import com.example.retail_loan_document_completeness_checker.dto.UpsertAiFieldsRequest.AiExtractedField;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The same field can occur in multiple files or segments of a mixed PDF. */
final class OcrFieldMapper {
    private static final Map<String, Map<String, String>> LABELS = Map.of(
            "NATIONAL_ID", Map.of("id_number", "Số giấy tờ", "full_name", "Họ và tên",
                    "date_of_birth", "Ngày sinh", "date_of_expiry", "Ngày hết hạn"),
            "LABOR_CONTRACT", Map.of("employer_name", "Đơn vị sử dụng lao động", "full_name", "Họ và tên",
                    "contract_type", "Loại hợp đồng", "monthly_salary", "Lương tháng",
                    "contract_end_date", "Ngày kết thúc hợp đồng", "signature_hint", "Dấu hiệu chữ ký"),
            "LOAN_APPLICATION", Map.of("full_name", "Họ và tên", "loan_amount", "Số tiền vay",
                    "loan_term_months", "Thời hạn vay (tháng)", "loan_purpose", "Mục đích vay",
                    "signature_hint", "Dấu hiệu chữ ký"),
            "BANK_STATEMENT", Map.of("account_number", "Số tài khoản",
                    "period_from", "Đầu kỳ sao kê", "period_to", "Cuối kỳ sao kê"));

    private OcrFieldMapper() {}

    // Legacy callers may still send a bare name for a single-document file.
    // Mixed PDFs should send the exact key returned by GET /fields.
    static AiExtractedField scope(AiExtractedField input) {
        if (input == null || input.fieldKey() == null || input.fileId() == null || input.fileId().isBlank()
                || LABELS.values().stream().noneMatch(labels -> labels.containsKey(input.fieldKey().trim()))) {
            return input;
        }
        return new AiExtractedField(input.fileId(), input.docType(), input.fieldKey().trim() + "@" + input.fileId() + ":1",
                input.fieldLabel(), input.rawValue(), input.normalizedValue(), input.pageNumber(), input.confidence());
    }

    static List<AiExtractedField> map(List<OcrFileResult> results) {
        List<AiExtractedField> fields = new ArrayList<>();
        for (var file : results) {
            if (file.segments() == null) continue; // Legacy classification-only response
            int previousEnd = 0;
            for (var segment : file.segments()) {
                if (segment == null || segment.pageStart() == null || segment.pageEnd() == null
                        || segment.pageStart() <= previousEnd || segment.pageEnd() < segment.pageStart()
                        || segment.pageEnd() > file.pages().size()) {
                    throw new IllegalArgumentException("Invalid OCR segment bounds");
                }
                previousEnd = segment.pageEnd();
                if (segment.fields() == null || segment.fields().isEmpty()) continue;
                var labels = segment.documentClass() == null ? null : LABELS.get(segment.documentClass());
                for (var item : segment.fields()) {
                    if (labels == null || item == null || item.field() == null || !labels.containsKey(item.field())
                            || item.pageAnchor() == null || item.pageAnchor() < segment.pageStart()
                            || item.pageAnchor() > segment.pageEnd()
                            || !item.pageAnchor().equals(file.pages().get(item.pageAnchor() - 1).pageAnchor())) {
                        throw new IllegalArgumentException("Invalid OCR field or source page");
                    }
                    String key = item.field() + "@" + file.fileId() + ":" + segment.pageStart();
                    fields.add(new AiExtractedField(file.fileId(), segment.documentClass(), key,
                            labels.get(item.field()), item.rawValue(), item.normalizedValue(),
                            item.pageAnchor(), item.confidence()));
                }
            }
        }
        return fields;
    }
}

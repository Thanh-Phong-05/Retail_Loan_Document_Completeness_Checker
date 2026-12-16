package com.example.retail_loan_document_completeness_checker.models;

/**
 * 5 mã nguyên nhân chuẩn hóa làm mất hiệu lực trạng thái READY_FOR_CREDIT_REVIEW (STALE).
 * Đồng bộ với workflow/retail_loan_completeness.dmn và docs/System_Status_Codes.md (v2.0).
 */
public enum StaleReasonCode {
    FILE_ADDED_OR_REPLACED("Tệp chứng từ bị thêm mới / thay thế"),
    MANIFEST_CHANGED("Danh mục tệp hồ sơ (Manifest) thay đổi"),
    CONTEXT_CHANGED("Ngữ cảnh / dữ liệu đầu vào hồ sơ thay đổi"),
    POLICY_VERSION_CHANGED("Phiên bản quy định / bảng luật DMN thay đổi"),
    EVIDENCE_OR_EXCEPTION_EXPIRED("Chứng từ hoặc phê duyệt ngoại lệ hết hạn");

    private final String displayLabel;

    StaleReasonCode(String displayLabel) {
        this.displayLabel = displayLabel;
    }

    public String getDisplayLabel() {
        return displayLabel;
    }
}

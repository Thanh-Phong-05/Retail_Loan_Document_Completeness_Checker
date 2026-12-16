package com.example.retail_loan_document_completeness_checker.models;

/**
 * 6 mã loại quyết định chuẩn hóa trong bảng lịch sử quyết định bất biến (DecisionHistory).
 * Đồng bộ với quy ước nhóm (Phúc & Lĩnh) và docs/System_Status_Codes.md (v2.0).
 */
public enum DecisionType {
    SNAPSHOT_VERIFIED("Xác nhận bản chụp hồ sơ đạt chuẩn"),
    EXCEPTION_REQUESTED("Yêu cầu phê duyệt ngoại lệ"),
    EXCEPTION_APPROVED("Phê duyệt ngoại lệ"),
    EXCEPTION_REJECTED("Từ chối ngoại lệ"),
    MARKED_STALE("Vô hiệu hóa trạng thái sẵn sàng (STALE)"),
    REOPENED("Mở lại lượt rà soát");

    private final String displayLabel;

    DecisionType(String displayLabel) {
        this.displayLabel = displayLabel;
    }

    public String getDisplayLabel() {
        return displayLabel;
    }
}

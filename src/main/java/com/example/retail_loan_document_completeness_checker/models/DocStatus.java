package com.example.retail_loan_document_completeness_checker.models;

// [SUB-301.2] Danh sách trạng thái tài liệu chuẩn theo System_Status_Codes.md
public enum DocStatus {
    PENDING,
    VALID,
    MISSING_BACK_SIDE,
    BLURRY,
    PERIOD_GAP,
    MISSING_SIGNATURE,
    UNKNOWN;

    public static DocStatus fromValue(String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return UNKNOWN;
        }
        try {
            return DocStatus.valueOf(rawValue.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return UNKNOWN;
        }
    }
}
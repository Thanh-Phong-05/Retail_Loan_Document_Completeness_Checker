package com.example.retail_loan_document_completeness_checker.models;

// [SUB-301.1] Danh sách loại tài liệu chuẩn đồng bộ theo System_Status_Codes.md
public enum DocType {
    NATIONAL_ID,
    LABOR_CONTRACT,
    BANK_STATEMENT,
    LOAN_APPLICATION,
    UNKNOWN;

    public static DocType fromValue(String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return UNKNOWN;
        }
        try {
            return DocType.valueOf(rawValue.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return UNKNOWN;
        }
    }
}
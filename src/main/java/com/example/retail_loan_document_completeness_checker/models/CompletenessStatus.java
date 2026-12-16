package com.example.retail_loan_document_completeness_checker.models;

// [SUB-104.1] Trạng thái tổng thể bộ hồ sơ (v2.0 bổ sung STALE)
public enum CompletenessStatus {
    INCOMPLETE,
    REVIEW_NEEDED,
    READY_FOR_CREDIT_REVIEW,
    STALE
}

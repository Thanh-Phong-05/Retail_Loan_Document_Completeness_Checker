package com.example.retail_loan_document_completeness_checker.exceptions;

import org.springframework.http.HttpStatus;

public class EvidenceExportException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public EvidenceExportException(HttpStatus status, String code, String detail) {
        super(detail);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}

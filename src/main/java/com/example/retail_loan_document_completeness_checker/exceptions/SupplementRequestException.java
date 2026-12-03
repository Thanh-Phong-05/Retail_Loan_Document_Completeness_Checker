package com.example.retail_loan_document_completeness_checker.exceptions;

import org.springframework.http.HttpStatus;

public class SupplementRequestException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public SupplementRequestException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
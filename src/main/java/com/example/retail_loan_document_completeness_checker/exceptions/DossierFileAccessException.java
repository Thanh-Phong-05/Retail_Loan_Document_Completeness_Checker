package com.example.retail_loan_document_completeness_checker.exceptions;

import org.springframework.http.HttpStatus;

public class DossierFileAccessException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public DossierFileAccessException(HttpStatus status, String code) {
        super(status == HttpStatus.UNAUTHORIZED
                ? "Authentication is required to read a dossier file"
                : "The caller has no verified access to this dossier file");
        this.status = status;
        this.code = code;
    }

    public DossierFileAccessException(HttpStatus status, String code, String message) {
        super(message != null && !message.isBlank()
                ? message
                : (status == HttpStatus.UNAUTHORIZED
                ? "Authentication is required to access this resource"
                : "The caller has no verified access to this resource"));
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }
}
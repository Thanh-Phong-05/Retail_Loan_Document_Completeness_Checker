package com.example.retail_loan_document_completeness_checker.exceptions;

import com.example.retail_loan_document_completeness_checker.models.IntakeInventory;
import java.util.List;

public class FileValidationException extends RuntimeException {
    private final String reasonCode;
    private final List<IntakeInventory.Item> items;

    public FileValidationException(String message) {
        this("INVALID_DOCUMENT", message);
    }

    public FileValidationException(String reasonCode, String message) {
        this(reasonCode, message, List.of());
    }

    public FileValidationException(String reasonCode, String message, List<IntakeInventory.Item> items) {
        super(message);
        this.items = List.copyOf(items);
        this.reasonCode = reasonCode;
    }

    public List<IntakeInventory.Item> items() { return items; }
    public String reasonCode() { return reasonCode; }
}

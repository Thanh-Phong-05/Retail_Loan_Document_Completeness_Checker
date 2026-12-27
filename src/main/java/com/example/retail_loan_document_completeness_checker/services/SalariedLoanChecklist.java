package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import java.util.List;

/** ASM-01 pilot. Repeated files do not replace a required document group. */
final class SalariedLoanChecklist {
    static final String PRODUCT = "UNSECURED_SALARIED_LOAN";
    static final List<DocType> REQUIRED = List.of(
            DocType.NATIONAL_ID, DocType.LABOR_CONTRACT, DocType.BANK_STATEMENT, DocType.LOAN_APPLICATION);

    private SalariedLoanChecklist() {}

    static DocType effectiveType(DocumentFile document) {
        return document.getReviewerOverrideDocType() != null
                ? document.getReviewerOverrideDocType()
                : document.getDocType();
    }
}

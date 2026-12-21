package com.example.retail_loan_document_completeness_checker.services;

import java.nio.file.Path;

/** Only a completed, explicit CLEAN verdict permits document parsing. */
@FunctionalInterface
public interface DocumentScanner {
    enum Verdict { CLEAN, REJECTED, UNAVAILABLE }
    Verdict scan(Path staged);
}

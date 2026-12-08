package com.example.retail_loan_document_completeness_checker.security;

import org.springframework.security.core.Authentication;

/** File read policy: persisted CUSTOMER ownership or the PO-approved OFFICER grant. */
public interface DossierFileScope {
    boolean mayRead(Authentication actor, String applicationId);
}

package com.example.retail_loan_document_completeness_checker.security;

import org.springframework.context.annotation.Profile;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component
@Profile("!test")
public class LocalConfirmCaseScope implements ConfirmCaseScope {

    @Override
    public boolean mayConfirm(Authentication authentication, String applicationId) {
        if (authentication == null || !authentication.isAuthenticated()
                || applicationId == null || applicationId.isBlank()) {
            return false;
        }
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_REVIEWER".equals(authority.getAuthority())
                        || "ROLE_OFFICER".equals(authority.getAuthority()));
    }
}
package com.example.retail_loan_document_completeness_checker.security;

import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** PO policy for reading/downloading files. Does not grant confirm or credit approval. */
@Component
public class PersistedDossierFileScope implements DossierFileScope {
    private final ApplicationRepository applications;

    public PersistedDossierFileScope(ApplicationRepository applications) {
        this.applications = applications;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean mayRead(Authentication actor, String applicationId) {
        if (!isIdentified(actor)) return false;
        if (hasRole(actor, "OFFICER") || hasRole(actor, "REVIEWER")) return true;
        if (!hasRole(actor, "CUSTOMER")) return false;
        // Java equality is intentional: SQL Server's default collation may ignore case/accents.
        return applications.findById(applicationId)
                .map(application -> actor.getName().equals(application.getOwnerSubject()))
                .orElse(false);
    }

    public static boolean isIdentified(Authentication actor) {
        return actor != null && actor.isAuthenticated()
                && !(actor instanceof AnonymousAuthenticationToken)
                && actor.getName() != null && !actor.getName().isBlank();
    }

    public static boolean hasRole(Authentication actor, String role) {
        return actor.getAuthorities().stream()
                .anyMatch(authority -> ("ROLE_" + role).equals(authority.getAuthority()));
    }
}
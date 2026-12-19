package com.example.retail_loan_document_completeness_checker.security;

import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

@Service
public class DossierFileAuthorizationService {

    private final ObjectProvider<DossierFileScope> scopes;

    public DossierFileAuthorizationService(ObjectProvider<DossierFileScope> scopes) {
        this.scopes = scopes;
    }

    public void requireRead(Authentication actor, String applicationId) {
        if (actor == null || !actor.isAuthenticated() || actor instanceof AnonymousAuthenticationToken
                || actor.getName() == null || actor.getName().isBlank()) {
            throw new DossierFileAccessException(HttpStatus.UNAUTHORIZED, "FILE_AUTHENTICATION_REQUIRED");
        }

        boolean allowedRole = actor.getAuthorities().stream().anyMatch(authority ->
                "ROLE_CUSTOMER".equals(authority.getAuthority())
                        || "ROLE_OFFICER".equals(authority.getAuthority())
                        || "ROLE_REVIEWER".equals(authority.getAuthority())
                        || "ROLE_CHECKER".equals(authority.getAuthority()));
        DossierFileScope scope = scopes.getIfAvailable();
        if (!allowedRole || scope == null || !scope.mayRead(actor, applicationId)) {
            throw new DossierFileAccessException(HttpStatus.FORBIDDEN, "FILE_ACCESS_DENIED");
        }
    }
}
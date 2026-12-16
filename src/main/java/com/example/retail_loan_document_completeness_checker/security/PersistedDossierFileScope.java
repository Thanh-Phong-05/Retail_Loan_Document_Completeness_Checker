package com.example.retail_loan_document_completeness_checker.security;

import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** PO policy for reading/downloading files. Does not grant confirm or credit approval. */
@Component
public class PersistedDossierFileScope implements DossierFileScope {
    private final ApplicationRepository applications;
    private final LenderContextResolver lenderContextResolver;

    @Autowired
    public PersistedDossierFileScope(ApplicationRepository applications, LenderContextResolver lenderContextResolver) {
        this.applications = applications;
        this.lenderContextResolver = lenderContextResolver;
    }

    public PersistedDossierFileScope(ApplicationRepository applications) {
        this(applications, new LenderContextResolver());
    }

    @Override
    @Transactional(readOnly = true)
    public boolean mayRead(Authentication actor, String applicationId) {
        if (!isIdentified(actor)) return false;

        boolean isStaff = hasRole(actor, "OFFICER")
                || hasRole(actor, "REVIEWER")
                || hasRole(actor, "CHECKER");
        Optional<Application> found = applications.findById(applicationId);

        // Nếu hồ sơ chưa tồn tại: cho phép cán bộ nghiệp vụ đi tiếp để tầng Service trả về 404 Not Found;
        // còn CUSTOMER bị từ chối (403) để tránh dò mã hồ sơ.
        if (found.isEmpty()) {
            return isStaff;
        }

        Application application = found.get();
        String actorLender = lenderContextResolver.resolveLenderId(actor);
        String appLender = LenderContextResolver.normalizeLenderId(application.getLenderId());
        if (!actorLender.equalsIgnoreCase(appLender)) {
            return false;
        }

        if (isStaff) return true;
        if (!hasRole(actor, "CUSTOMER")) return false;
        // Java equality is intentional: SQL Server's default collation may ignore case/accents.
        return actor.getName().equals(application.getOwnerSubject());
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
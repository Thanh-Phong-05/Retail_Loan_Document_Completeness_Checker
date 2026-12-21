package com.example.retail_loan_document_completeness_checker.security;

import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
@Profile("!test")
public class LocalConfirmCaseScope implements ConfirmCaseScope {

    private final ObjectProvider<ApplicationRepository> applicationRepositories;
    private final ObjectProvider<LenderContextResolver> lenderContextResolvers;

    @Autowired
    public LocalConfirmCaseScope(
            ObjectProvider<ApplicationRepository> applicationRepositories,
            ObjectProvider<LenderContextResolver> lenderContextResolvers
    ) {
        this.applicationRepositories = applicationRepositories;
        this.lenderContextResolvers = lenderContextResolvers;
    }

    @Override
    public boolean mayConfirm(Authentication authentication, String applicationId) {
        if (authentication == null || !authentication.isAuthenticated()
                || applicationId == null || applicationId.isBlank()) {
            return false;
        }
        boolean allowedRole = authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_REVIEWER".equals(authority.getAuthority())
                        || "ROLE_OFFICER".equals(authority.getAuthority()));
        if (!allowedRole) {
            return false;
        }

        ApplicationRepository appRepo = applicationRepositories != null
                ? applicationRepositories.getIfAvailable()
                : null;
        if (appRepo == null) {
            return false;
        }

        LenderContextResolver resolver = lenderContextResolvers != null
                && lenderContextResolvers.getIfAvailable() != null
                ? lenderContextResolvers.getIfAvailable()
                : new LenderContextResolver();

        Optional<Application> found = appRepo.findById(applicationId);
        // Neu ho so khong ton tai, cho phep di tiep de ConfirmService tra 404 thay vi 403
        if (found.isEmpty()) {
            return true;
        }

        String actorLender = resolver.resolveLenderId(authentication);
        String appLender = LenderContextResolver.normalizeLenderId(found.get().getLenderId());
        return LenderContextResolver.sameLender(actorLender, appLender);
    }
}
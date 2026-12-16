package com.example.retail_loan_document_completeness_checker.security;

import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Component
public class LenderContextResolver {

    public static final String DEFAULT_LENDER_ID = "LENDER_DEFAULT";
    public static final String LENDER_HEADER = "X-Lender-Id";
    private static final String LENDER_AUTHORITY_PREFIX = "LENDER_";

    public String resolveCurrentLenderId() {
        return resolveLenderId(SecurityContextHolder.getContext().getAuthentication());
    }

    public String resolveLenderId(Authentication authentication) {
        String authorityLender = extractLenderFromAuthorities(authentication);
        String headerLender = extractLenderFromRequestHeader();

        if (authorityLender != null) {
            if (headerLender != null && !authorityLender.equalsIgnoreCase(headerLender)) {
                throw new DossierFileAccessException(HttpStatus.FORBIDDEN, "CROSS_LENDER_HEADER_MISMATCH");
            }
            return authorityLender;
        }
        if (headerLender != null) {
            return headerLender;
        }
        return DEFAULT_LENDER_ID;
    }

    public void requireSameLender(String resourceLenderId) {
        String actorLender = resolveCurrentLenderId();
        String targetLender = normalizeLenderId(resourceLenderId);
        if (!actorLender.equalsIgnoreCase(targetLender)) {
            throw new DossierFileAccessException(HttpStatus.FORBIDDEN, "CROSS_LENDER_ACCESS_DENIED");
        }
    }

    public void requireSameLender(Authentication authentication, String resourceLenderId) {
        String actorLender = resolveLenderId(authentication);
        String targetLender = normalizeLenderId(resourceLenderId);
        if (!actorLender.equalsIgnoreCase(targetLender)) {
            throw new DossierFileAccessException(HttpStatus.FORBIDDEN, "CROSS_LENDER_ACCESS_DENIED");
        }
    }

    public static String normalizeLenderId(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_LENDER_ID;
        }
        return raw.trim().toUpperCase();
    }

    private String extractLenderFromAuthorities(Authentication authentication) {
        if (authentication == null || authentication.getAuthorities() == null) {
            return null;
        }
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            String value = authority.getAuthority();
            if (value != null && value.startsWith(LENDER_AUTHORITY_PREFIX)
                    && value.length() > LENDER_AUTHORITY_PREFIX.length()) {
                return value.substring(LENDER_AUTHORITY_PREFIX.length()).trim().toUpperCase();
            }
        }
        return null;
    }

    private String extractLenderFromRequestHeader() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs)) {
            return null;
        }
        HttpServletRequest request = attrs.getRequest();
        String header = request.getHeader(LENDER_HEADER);
        if (header == null || header.isBlank()) {
            return null;
        }
        String cleaned = header.trim().toUpperCase();
        if (!cleaned.matches("[A-Z0-9_-]{1,50}")) {
            throw new DossierFileAccessException(HttpStatus.BAD_REQUEST, "INVALID_LENDER_ID");
        }
        return cleaned;
    }
}
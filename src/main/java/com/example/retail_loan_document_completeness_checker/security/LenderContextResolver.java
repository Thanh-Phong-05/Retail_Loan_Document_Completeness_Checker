package com.example.retail_loan_document_completeness_checker.security;

import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Locale;

@Component
public class LenderContextResolver {

    private static final Logger log = LoggerFactory.getLogger(LenderContextResolver.class);

    public static final String DEFAULT_LENDER_ID = "LENDER_DEFAULT";
    public static final String LENDER_HEADER = "X-Lender-Id";
    private static final String LENDER_AUTHORITY_PREFIX = "LENDER_";

    /** A default inferred from an absent claim is not proof of export scope. */
    public boolean hasExplicitLender(Authentication authentication) {
        String claim = extractLenderFromAuthorities(authentication);
        return claim != null && claim.matches("LENDER_[A-Z0-9_-]+") && claim.length() <= 50;
    }

    public String resolveCurrentLenderId() {
        return resolveLenderId(SecurityContextHolder.getContext().getAuthentication());
    }

    public String resolveLenderId(Authentication authentication) {
        String authorityLender = extractLenderFromAuthorities(authentication);
        String headerLender = extractLenderFromRequestHeader();

        if (authorityLender != null) {
            if (headerLender != null && !sameLender(authorityLender, headerLender)) {
                log.warn("403 CROSS_LENDER_HEADER_MISMATCH authLender={} headerLender={}", authorityLender, headerLender);
                throw new DossierFileAccessException(
                        HttpStatus.FORBIDDEN,
                        "CROSS_LENDER_HEADER_MISMATCH",
                        "X-Lender-Id header does not match authenticated lender claim"
                );
            }
            return authorityLender;
        }
        if (headerLender != null && !sameLender(DEFAULT_LENDER_ID, headerLender)) {
            log.warn("403 CROSS_LENDER_HEADER_MISMATCH defaultLender={} headerLender={}", DEFAULT_LENDER_ID, headerLender);
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "CROSS_LENDER_HEADER_MISMATCH",
                    "X-Lender-Id header cannot override default lender scope without a lender claim"
            );
        }
        return DEFAULT_LENDER_ID;
    }

    public void requireSameLender(String resourceLenderId) {
        requireSameLender(SecurityContextHolder.getContext().getAuthentication(), resourceLenderId);
    }

    public void requireSameLender(Authentication authentication, String resourceLenderId) {
        String actorLender = resolveLenderId(authentication);
        if (!sameLender(actorLender, resourceLenderId)) {
            log.warn("403 CROSS_LENDER_ACCESS_DENIED actor={} actorLender={} resourceLender={}",
                    authentication != null ? authentication.getName() : "anonymous",
                    actorLender,
                    normalizeLenderId(resourceLenderId));
            throw new DossierFileAccessException(
                    HttpStatus.FORBIDDEN,
                    "CROSS_LENDER_ACCESS_DENIED",
                    "Cross-lender access to this resource is forbidden"
            );
        }
    }

    public static boolean sameLender(String left, String right) {
        return canonicalKey(left).equalsIgnoreCase(canonicalKey(right));
    }

    public static String normalizeLenderId(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_LENDER_ID;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if ("DEFAULT_LENDER".equals(upper)) {
            return DEFAULT_LENDER_ID;
        }
        return upper;
    }

    public static String toAuthority(String raw) {
        String normalized = normalizeLenderId(raw);
        return normalized.startsWith(LENDER_AUTHORITY_PREFIX)
                ? normalized
                : LENDER_AUTHORITY_PREFIX + normalized;
    }

    private static String canonicalKey(String raw) {
        String normalized = normalizeLenderId(raw);
        if (normalized.startsWith(LENDER_AUTHORITY_PREFIX)
                && normalized.length() > LENDER_AUTHORITY_PREFIX.length()) {
            return normalized.substring(LENDER_AUTHORITY_PREFIX.length());
        }
        return normalized;
    }

    private String extractLenderFromAuthorities(Authentication authentication) {
        if (authentication == null || authentication.getAuthorities() == null) {
            return null;
        }
        String resolved = null;
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            String value = authority.getAuthority();
            if (value != null && value.startsWith(LENDER_AUTHORITY_PREFIX)
                    && value.length() > LENDER_AUTHORITY_PREFIX.length()) {
                String candidate = normalizeLenderId(value);
                if (resolved != null && !sameLender(resolved, candidate)) {
                    throw new DossierFileAccessException(
                            HttpStatus.FORBIDDEN,
                            "AMBIGUOUS_LENDER_CLAIM",
                            "Authenticated principal has conflicting lender claims"
                    );
                }
                resolved = candidate;
            }
        }
        return resolved;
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
        String cleaned = header.trim().toUpperCase(Locale.ROOT);
        if (!cleaned.matches("[A-Z0-9_-]{1,50}")) {
            throw new DossierFileAccessException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_LENDER_ID",
                    "X-Lender-Id header format is invalid"
            );
        }
        return normalizeLenderId(cleaned);
    }
}
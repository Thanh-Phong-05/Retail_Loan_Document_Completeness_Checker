package com.example.retail_loan_document_completeness_checker.security;

import java.util.regex.Pattern;

/**
 * Masks sensitive Vietnamese identity/account numbers in logs, alerts, and exports (RFP SEC 03).
 */
public final class PiiMaskingUtil {

    private static final Pattern LONG_DIGITS = Pattern.compile("\\b(\\d{4})(\\d{3,8})(\\d{2,4})\\b");

    private PiiMaskingUtil() {}

    public static String maskIdentifier(String raw) {
        if (raw == null || raw.isBlank()) return raw;
        String trimmed = raw.trim();
        if (trimmed.matches("\\d{9,12}")) {
            return trimmed.substring(0, 4) + "****" + trimmed.substring(trimmed.length() - 4);
        }
        return trimmed;
    }

    public static String maskText(String text) {
        if (text == null || text.isBlank()) return text;
        return LONG_DIGITS.matcher(text).replaceAll("$1****$3");
    }
}

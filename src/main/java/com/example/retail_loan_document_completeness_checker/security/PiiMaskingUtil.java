package com.example.retail_loan_document_completeness_checker.security;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PiiMaskingUtil {

    private static final Pattern AUTHORIZATION_HEADER =
            Pattern.compile("(?i)(authorization\\s*[:=]\\s*(?:bearer|basic)\\s+)([^\\s,;]+)");

    private static final Pattern SENSITIVE_SECRET =
            Pattern.compile(
                    "(?i)(\"?(?:password|passwd|pwd|m[aậ]t\\s*kh[aẩ]u|secret|api[_-]?key|access[_-]?token|refresh[_-]?token|token)\"?\\s*[:=]\\s*)(?:\"([^\"]*)\"|'([^']*)'|([^\\s,;|}]+))",
                    Pattern.UNICODE_CASE
            );

    private static final Pattern PROTECTED_REFERENCE =
            Pattern.compile("(?<![0-9A-Fa-f])[0-9A-Fa-f]{64}(?![0-9A-Fa-f])"
                    + "|(?<=^exportId=)[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}(?=;dossierVersion=)");

    private static final Pattern ACCOUNT_FIELD =
            Pattern.compile(
                    "(?i)(\"?(?:stk|so[_\\s]*tai[_\\s]*khoan|s[oố][_\\s]*t[aà]i[_\\s]*kho[aả]n|bank[_-]?account|account[_-]?no|account[_-]?number|card[_-]?no|so[_\\s]*the|s[oố][_\\s]*th[eẻ])\"?\\s*(?:[:=]\\s*|\\s+)\"?)(\\d[\\d\\s-]{4,22}\\d)(\"?)",
                    Pattern.UNICODE_CASE
            );

    private static final Pattern SALARY_FIELD =
            Pattern.compile(
                    "(?i)(\"?(?:luong|lương|monthly[_-]?income|net[_-]?salary|gross[_-]?salary|salary|thu\\s*nh[aậ]p)\"?\\s*(?:[:=]\\s*|\\s+)\"?)((?:\\d{1,3}(?:[.,]\\d{3})+|\\d{6,}|\\d+(?:[.,]\\d+)?)\\s*(?:vnd|vnđ|đồng|dong|đ|trieu|triệu|tr)|\\d{1,3}(?:[.,]\\d{3})+|\\d{6,})(\"?)",
                    Pattern.UNICODE_CASE
            );

    private static final Pattern SALARY_KV_SHORT =
            Pattern.compile(
                    "(?i)(\"?(?:luong|lương|monthly[_-]?income|net[_-]?salary|gross[_-]?salary|salary|thu\\s*nh[aậ]p)\"?\\s*[:=]\\s*\"?)(\\d[\\d.,]*)(\"?)",
                    Pattern.UNICODE_CASE
            );

    private static final Pattern CURRENCY_AMOUNT =
            Pattern.compile(
                    "(?i)(?<!\\d)(?:\\d{1,3}(?:[.,]\\d{3}){2,}|\\d{6,})\\s*(?:vnd|vnđ|đồng|dong)(?![A-Za-z])",
                    Pattern.UNICODE_CASE
            );

    private static final Pattern EMAIL_ADDRESS =
            Pattern.compile("([A-Za-z0-9._%+-])[A-Za-z0-9._%+-]*(@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})");

    private static final Pattern SEPARATED_LONG_DIGITS =
            Pattern.compile("(?<![A-Za-z0-9-])(\\d{3,4})(?:[\\s-]\\d{3,4}){1,3}[\\s-]\\d{3,6}(?!\\d)");

    private static final Pattern CONTIGUOUS_LONG_DIGITS =
            Pattern.compile("(?<!\\d)(\\d{9,24})(?!\\d)");

    private PiiMaskingUtil() {}

    public static String maskIdentifier(String raw) {
        if (raw == null || raw.isBlank()) {
            return raw;
        }
        String trimmed = raw.trim();
        if (trimmed.matches("[\\d\\s-]+")) {
            String digitsOnly = trimmed.replaceAll("[\\s-]", "");
            if (digitsOnly.matches("\\d{9,24}")) {
                return maskDigits(digitsOnly);
            }
        }
        return maskText(trimmed);
    }

    public static String maskText(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        String masked = AUTHORIZATION_HEADER.matcher(text).replaceAll("$1[REDACTED]");
        masked = maskSecrets(masked);

        List<String[]> protectedReferences = new ArrayList<>();
        masked = protectReferences(masked, protectedReferences);

        masked = ACCOUNT_FIELD.matcher(masked).replaceAll("$1[REDACTED]$3");
        masked = SALARY_FIELD.matcher(masked).replaceAll("$1[REDACTED]$3");
        masked = SALARY_KV_SHORT.matcher(masked).replaceAll("$1[REDACTED]$3");
        masked = CURRENCY_AMOUNT.matcher(masked).replaceAll("[REDACTED_AMOUNT]");
        masked = EMAIL_ADDRESS.matcher(masked).replaceAll("$1***$2");
        masked = SEPARATED_LONG_DIGITS.matcher(masked).replaceAll("$1****");
        masked = maskContiguousDigits(masked);

        return restoreReferences(masked, protectedReferences);
    }

    private static String maskSecrets(String input) {
        Matcher matcher = SENSITIVE_SECRET.matcher(input);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String prefix = matcher.group(1);
            String replacement;
            if (matcher.group(2) != null) {
                replacement = prefix + "\"[REDACTED]\"";
            } else if (matcher.group(3) != null) {
                replacement = prefix + "'[REDACTED]'";
            } else {
                replacement = prefix + "[REDACTED]";
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String protectReferences(String input, List<String[]> hashes) {
        Matcher matcher = PROTECTED_REFERENCE.matcher(input);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String token = "__SHA256_HOLD_" + hashes.size() + "__";
            while (input.contains(token)) {
                token = token + "_X";
            }
            hashes.add(new String[]{token, matcher.group()});
            matcher.appendReplacement(sb, Matcher.quoteReplacement(token));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String restoreReferences(String input, List<String[]> hashes) {
        String restored = input;
        for (String[] entry : hashes) {
            restored = restored.replace(entry[0], entry[1]);
        }
        return restored;
    }

    private static String maskContiguousDigits(String input) {
        Matcher matcher = CONTIGUOUS_LONG_DIGITS.matcher(input);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            matcher.appendReplacement(sb, Matcher.quoteReplacement(maskDigits(matcher.group(1))));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String maskDigits(String digitsOnly) {
        int len = digitsOnly.length();
        if (len <= 9) {
            return digitsOnly.substring(0, 2) + "****" + digitsOnly.substring(len - 2);
        }
        if (len == 10) {
            return digitsOnly.substring(0, 3) + "****" + digitsOnly.substring(len - 3);
        }
        if (len <= 12) {
            return digitsOnly.substring(0, 3) + "****" + digitsOnly.substring(len - 4);
        }
        return digitsOnly.substring(0, 4) + "****" + digitsOnly.substring(len - 4);
    }
}
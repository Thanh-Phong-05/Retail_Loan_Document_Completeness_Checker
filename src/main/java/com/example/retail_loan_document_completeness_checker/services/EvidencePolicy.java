package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.DocType;
import java.util.EnumMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Optional lender-supplied mapping for one product, captured on intake. Never infer it at export. */
record EvidencePolicy(String version, Map<DocType,String> requirements) {
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,49}");
    static final EvidencePolicy ABSENT = new EvidencePolicy(null, Map.of());

    static EvidencePolicy read(String binding, Application app) {
        if (binding == null || binding.isBlank()) return ABSENT;
        String[] parts = binding.split(";", -1);
        if (parts.length != 7 || !CODE.matcher(parts[0]).matches() || !CODE.matcher(parts[1]).matches()
                || !CODE.matcher(parts[2]).matches()) throw invalid();
        var ids = new EnumMap<DocType,String>(DocType.class);
        for (int i = 3; i < parts.length; i++) {
            String[] pair = parts[i].split("=", -1);
            if (pair.length != 2 || !CODE.matcher(pair[1]).matches() || ids.containsValue(pair[1])) throw invalid();
            var kind = DocType.fromValue(pair[0]);
            if (!kind.name().equals(pair[0]) || kind == DocType.UNKNOWN
                    || ids.put(kind, pair[1]) != null) throw invalid();
        }
        if (!app.hasAssignedLender() || !parts[0].equals(app.getLenderId())
                || !parts[1].equals(app.getProductType())) return ABSENT;
        return new EvidencePolicy(parts[2], Map.copyOf(ids));
    }

    String requirementId(DocType type) {
        return type == null ? null : requirements.get(type);
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid evidence policy configuration");
    }
}

package com.example.retail_loan_document_completeness_checker.models;

import jakarta.persistence.AttributeConverter;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

/** Immutable receipt for one dossier version. No filenames, paths or free-form error text. */
public record IntakeInventory(String batchId, int declaredCount, int receivedCount, List<Item> items) {
    public record Item(String clientFileId, String state, String reasonCode, String source, String fileId) {}

    public IntakeInventory {
        items = List.copyOf(items);
        if (declaredCount != items.size() || receivedCount < 1 || declaredCount > 20
                || receivedCount != items.stream().filter(i -> "RECEIVED".equals(i.state())).count()) {
            throw new IllegalArgumentException("Invalid intake counts");
        }
    }

    public boolean incomplete() {
        return receivedCount != declaredCount;
    }

    @jakarta.persistence.Converter
    public static class Converter implements AttributeConverter<IntakeInventory, String> {
        private static final JsonMapper JSON = JsonMapper.builder().build();

        @Override
        public String convertToDatabaseColumn(IntakeInventory value) {
            return value == null ? null : JSON.writeValueAsString(value);
        }

        @Override
        public IntakeInventory convertToEntityAttribute(String json) {
            return json == null ? null : JSON.readValue(json, IntakeInventory.class);
        }
    }
}

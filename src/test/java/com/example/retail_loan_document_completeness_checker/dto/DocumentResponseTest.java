package com.example.retail_loan_document_completeness_checker.dto;

import com.example.retail_loan_document_completeness_checker.models.DocStatus;
import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DocumentResponseTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void shouldSerializeDocumentResponseWithReasonToJson() throws Exception {
        DocumentResponse response = new DocumentResponse(
                "FILE-001",
                DocType.NATIONAL_ID,
                "cccd.pdf",
                "application/pdf",
                2048L,
                "sha256hash",
                DocStatus.BLURRY,
                "Image is blurry and ID number is unreadable",
                null,
                2,
                1
        );

        String json = objectMapper.writeValueAsString(response);
        JsonNode root = objectMapper.readTree(json);

        assertEquals("FILE-001", root.get("fileId").asText());
        assertEquals("NATIONAL_ID", root.get("docType").asText());
        assertEquals("BLURRY", root.get("status").asText());
        assertEquals("Image is blurry and ID number is unreadable", root.get("reason").asText());
        assertEquals(2, root.get("pageCount").asInt());
        assertEquals(1, root.get("pageAnchor").asInt());
    }

    @Test
    void shouldSerializeNullReasonWhenDocumentIsPending() throws Exception {
        DocumentResponse response = new DocumentResponse(
                "FILE-002",
                DocType.UNKNOWN,
                "statement.pdf",
                "application/pdf",
                1024L,
                "sha256hash2",
                DocStatus.PENDING,
                null,
                null,
                0,
                0
        );

        String json = objectMapper.writeValueAsString(response);
        JsonNode root = objectMapper.readTree(json);

        assertTrue(root.has("reason"));
        assertTrue(root.get("reason").isNull());
    }
}
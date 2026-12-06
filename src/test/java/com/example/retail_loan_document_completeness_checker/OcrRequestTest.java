
package com.example.retail_loan_document_completeness_checker;

import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeRequest;
import com.example.retail_loan_document_completeness_checker.dto.OcrFileRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OcrRequestTest {

    @Test
    void shouldConvertOcrRequestToJson() throws Exception {

        OcrFileRequest file = new OcrFileRequest(
                "FILE001",
                "cccd.pdf",
                "uploads/APP001/cccd.pdf"
        );

        OcrAnalyzeRequest request = new OcrAnalyzeRequest(
                "APP001",
                1,
                List.of(file)
        );

        ObjectMapper objectMapper = new ObjectMapper();

        String json = objectMapper.writeValueAsString(request);

        JsonNode root = objectMapper.readTree(json);
        JsonNode fileNode = root.get("files").get(0);

        assertEquals("APP001", root.get("applicationId").asText());
        assertEquals(1, root.get("dossierVersion").asInt());
        assertEquals("FILE001", fileNode.get("fileId").asText());
        assertEquals("cccd.pdf", fileNode.get("fileName").asText());

        assertEquals(
                "uploads/APP001/cccd.pdf",
                fileNode.get("filePath").asText()
        );

        assertFalse(fileNode.has("storagePath"));
    }
}

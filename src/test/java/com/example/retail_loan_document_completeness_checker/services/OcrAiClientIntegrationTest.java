
package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeRequest;
import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeResponse;
import com.example.retail_loan_document_completeness_checker.dto.OcrFileRequest;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class OcrAiClientIntegrationTest {

    private static boolean isAiServiceReachable() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", 8000), 1000);
            return true;
        } catch (IOException ignored) {
            return false;
        }
    }

    @Test
    void shouldCallPythonAiApiSuccessfully() {
        Assumptions.assumeTrue(
                isAiServiceReachable(),
                "Skipping live AI integration test because Python AI service is not running on port 8000"
        );

        OcrAiClient client = new OcrAiClient("http://localhost:8000");

        Path sampleDirectory = Path.of(
                "ai", "classifier", "sample"
        ).toAbsolutePath().normalize();

        List<OcrFileRequest> files = List.of(
                new OcrFileRequest(
                        "FILE001",
                        "1.pdf",
                        sampleDirectory.resolve("1.pdf").toString()
                ),
                new OcrFileRequest(
                        "FILE002",
                        "2.pdf",
                        sampleDirectory.resolve("2.pdf").toString()
                ),
                new OcrFileRequest(
                        "FILE003",
                        "3.pdf",
                        sampleDirectory.resolve("3.pdf").toString()
                ),
                new OcrFileRequest(
                        "FILE004",
                        "4.pdf",
                        sampleDirectory.resolve("4.pdf").toString()
                )
        );

        OcrAnalyzeRequest request = new OcrAnalyzeRequest(
                "APP001",
                1,
                files
        );

        OcrAnalyzeResponse response = client.analyze(request);

        assertNotNull(response);
        assertEquals("APP001", response.applicationId());
        assertEquals(1, response.dossierVersion());
        assertNotNull(response.results());
        assertEquals(4, response.results().size());

        Map<String, String> expectedClasses = Map.of(
                "1.pdf", "NATIONAL_ID",
                "2.pdf", "LABOR_CONTRACT",
                "3.pdf", "BANK_STATEMENT",
                "4.pdf", "LOAN_APPLICATION"
        );

        for (var result : response.results()) {
            assertNull(
                    result.error(),
                    "AI returned an error for " + result.fileName()
            );

            assertFalse(
                    result.pages().isEmpty(),
                    "No pages returned for " + result.fileName()
            );

            assertEquals(
                    expectedClasses.get(result.fileName()),
                    result.pages().get(0).documentClass(),
                    "Unexpected document class for " + result.fileName()
            );
        }
    }
}

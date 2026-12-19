
package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeRequest;
import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeResponse;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class OcrAiClientTest {

    @Test
    void shouldRetryAfterReadTimeoutAndSucceedWhenApiRecovers()
            throws Exception {

        AtomicInteger requestCount = new AtomicInteger();

        HttpServer server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0),
                0
        );

        server.createContext("/api/ai/analyze", exchange -> {

            int currentAttempt = requestCount.incrementAndGet();

            try {
                exchange.getRequestBody().readAllBytes();

                if (currentAttempt == 1) {
                    // Giả lập Python API phản hồi chậm gây read timeout.
                    Thread.sleep(500);
                }

                byte[] response = """
                        {
                            "applicationId": "APP001",
                            "dossierVersion": 1,
                            "results": []
                        }
                        """.getBytes(java.nio.charset.StandardCharsets.UTF_8);

                exchange.getResponseHeaders().add(
                        "Content-Type",
                        "application/json"
                );

                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);

            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();

            } catch (java.io.IOException ex) {
                // Client có thể đóng kết nối sau khi timeout lần đầu.
            } finally {
                exchange.close();
            }
        });

        server.start();

        try {
            String baseUrl = "http://127.0.0.1:"
                    + server.getAddress().getPort();

            OcrAiClient client = new OcrAiClient(
                    baseUrl,
                    Duration.ofSeconds(2),
                    Duration.ofMillis(150)
            );

            OcrAnalyzeRequest request = new OcrAnalyzeRequest(
                    "APP001",
                    1,
                    List.of()
            );

            OcrAnalyzeResponse response = client.analyze(request);

            assertNotNull(response);
            assertEquals(2, requestCount.get());

        } finally {
            server.stop(0);
        }
    }
}


package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeRequest;
import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Service
public class OcrAiClient {

    private static final int MAX_ATTEMPTS = 3;

    private final RestClient restClient;

    /**
     * Constructor tương thích với code/test cũ
     * đang khởi tạo OcrAiClient bằng một tham số baseUrl.
     */
    public OcrAiClient(String baseUrl) {
        this(
                baseUrl,
                Duration.ofSeconds(10),
                Duration.ofSeconds(60)
        );
    }

    /**
     * Constructor được Spring sử dụng.
     * Timeout được lấy từ application.properties.
     */
    @Autowired
    public OcrAiClient(
            @Value("${app.ai.base-url:http://127.0.0.1:8000}") String baseUrl,
            @Value("${app.ai.connect-timeout:10s}") Duration connectTimeout,
            @Value("${app.ai.read-timeout:60s}") Duration readTimeout
    ) {
        var httpClient = java.net.http.HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .build();

        var requestFactory =
                new org.springframework.http.client.JdkClientHttpRequestFactory(httpClient);

        requestFactory.setReadTimeout(readTimeout);

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    /**
     * Gọi Python AI API và retry khi gặp lỗi mạng,
     * timeout hoặc HTTP 5xx.
     *
     * HTTP 4xx không retry.
     */
    public OcrAnalyzeResponse analyze(OcrAnalyzeRequest request) {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                return restClient.post()
                        .uri("/api/ai/analyze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(request)
                        .retrieve()
                        .body(OcrAnalyzeResponse.class);

            } catch (HttpClientErrorException ex) {
                // Lỗi HTTP 4xx: không retry.
                throw ex;

            } catch (org.springframework.web.client.HttpServerErrorException
                     | ResourceAccessException ex) {

                if (attempt == MAX_ATTEMPTS) {
                    throw ex;
                }

                sleepBeforeRetry(attempt);
            }
        }

        throw new IllegalStateException("OCR AI API failed after retries");
    }

    private void sleepBeforeRetry(int attempt) {
        long delayMillis = attempt * 1000L;

        try {
            Thread.sleep(delayMillis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Interrupted while waiting to retry OCR AI API",
                    ex
            );
        }
    }
}

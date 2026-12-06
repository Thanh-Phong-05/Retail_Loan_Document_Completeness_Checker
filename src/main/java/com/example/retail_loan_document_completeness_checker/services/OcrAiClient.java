
package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeRequest;
import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeResponse;

import java.net.http.HttpClient;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

@Service
public class OcrAiClient {

    private static final Logger log =
            LoggerFactory.getLogger(OcrAiClient.class);

    private static final int MAX_ATTEMPTS = 3;

    private final RestClient restClient;

    public OcrAiClient(
            @Value("${app.ai.base-url:http://127.0.0.1:8000}") String baseUrl
    ) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(httpClient);

        requestFactory.setReadTimeout(Duration.ofSeconds(60));

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    public OcrAnalyzeResponse analyze(OcrAnalyzeRequest request) {

        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {

            try {
                OcrAnalyzeResponse response = restClient.post()
                        .uri("/api/ai/analyze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(request)
                        .retrieve()
                        .body(OcrAnalyzeResponse.class);

                if (response == null) {
                    throw new IllegalStateException(
                            "Python AI API returned an empty response"
                    );
                }

                return response;

            } catch (HttpClientErrorException ex) {

                // HTTP 4xx: lỗi request, không retry.
                log.error(
                        "Python AI API rejected request. HTTP status: {}",
                        ex.getStatusCode().value()
                );

                throw ex;

            } catch (HttpServerErrorException | ResourceAccessException ex) {

                // HTTP 5xx hoặc lỗi kết nối/timeout: có thể retry.
                if (attempt == MAX_ATTEMPTS) {
                    log.error(
                            "Python AI Service unavailable after {} attempts",
                            MAX_ATTEMPTS,
                            ex
                    );

                    throw ex;
                }

                log.warn(
                        "Python AI Service temporary failure. Attempt {}/{}. Retrying...",
                        attempt,
                        MAX_ATTEMPTS,
                        ex
                );

                try {
                    // Backoff: lần retry thứ nhất chờ 1 giây,
                    // lần retry thứ hai chờ 2 giây.
                    Thread.sleep(1000L * attempt);

                } catch (InterruptedException interruptedException) {
                    Thread.currentThread().interrupt();

                    throw new IllegalStateException(
                            "Interrupted while waiting to retry Python AI API",
                            interruptedException
                    );
                }
            }
        }

        throw new IllegalStateException(
                "Unable to complete Python AI API request"
        );
    }
}

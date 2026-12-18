package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeResponse;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.WorkerExecutionLogRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.function.Function;

@Service
public class OcrCompletionService {

    private final OcrResultPersistenceService persistenceService;
    private final WorkerExecutionLogRepository executionLogRepository;
    private final DossierVersionRepository dossierVersionRepository;
    private final ObjectMapper objectMapper;
    private final EntityManager entityManager;

    public OcrCompletionService(
            OcrResultPersistenceService persistenceService,
            WorkerExecutionLogRepository executionLogRepository,
            DossierVersionRepository dossierVersionRepository,
            ObjectMapper objectMapper,
            EntityManager entityManager
    ) {
        this.persistenceService = persistenceService;
        this.executionLogRepository = executionLogRepository;
        this.dossierVersionRepository = dossierVersionRepository;
        this.objectMapper = objectMapper;
        this.entityManager = entityManager;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> saveResultsAndComplete(
            OcrAnalyzeResponse response,
            String applicationId,
            int dossierVersion,
            String idempotencyKey,
            String leaseToken,
            Function<com.example.retail_loan_document_completeness_checker.models.Application,
                    Map<String, Object>> dmnVariableBuilder
    ) {

        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency key is required");
        }

        if (leaseToken == null || leaseToken.isBlank()) {
            throw new IllegalArgumentException("Lease token is required");
        }

        if (dmnVariableBuilder == null) {
            throw new IllegalArgumentException("DMN variable builder is required");
        }

        // 1. Lưu kết quả OCR vào database.
        persistenceService.saveResults(response);

        // 2. Đọc lại hồ sơ sau khi lưu OCR.
        DossierVersion version = dossierVersionRepository
                .findByApplicationApplicationIdAndVersionNumber(
                        applicationId,
                        dossierVersion
                )
                .orElseThrow(() -> new IllegalStateException(
                        "Dossier version not found: "
                                + applicationId + " / " + dossierVersion
                ));

        // 3. Tạo DMN variables bằng logic hiện có trong OcrCheckWorker.
        Map<String, Object> dmnVariables =
                dmnVariableBuilder.apply(version.getApplication());

        if (dmnVariables == null) {
            throw new IllegalStateException("DMN variables must not be null");
        }

        // 4. Chuyển DMN variables thành JSON để lưu lại.
        String resultPayload;

        try {
            resultPayload = objectMapper.writeValueAsString(dmnVariables);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(
                    "Cannot serialize OCR completion result",
                    e
            );
        }

        // Đẩy các thay đổi OCR xuống database trong transaction hiện tại.
        entityManager.flush();

        // 5. Đánh dấu WorkerExecutionLog COMPLETED.
        int updated = executionLogRepository.completeLease(
                idempotencyKey,
                leaseToken,
                resultPayload,
                Instant.now()
        );

        if (updated != 1) {
            throw new IllegalStateException(
                    "Cannot complete worker execution lease: "
                            + idempotencyKey
            );
        }

        // 6. Trả DMN variables về Worker.
        return dmnVariables;
    }
}

package com.example.retail_loan_document_completeness_checker.workers;

import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeRequest;
import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeResponse;
import com.example.retail_loan_document_completeness_checker.dto.OcrFileRequest;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.services.DocumentIntegrity;
import com.example.retail_loan_document_completeness_checker.models.WorkflowCorrelation;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.WorkflowCorrelationRepository;
import com.example.retail_loan_document_completeness_checker.services.OcrAiClient;
import com.example.retail_loan_document_completeness_checker.services.OcrCompletionService;
import com.example.retail_loan_document_completeness_checker.services.WorkerExecutionLogService;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.camunda.zeebe.client.api.response.ActivatedJob;
import io.camunda.zeebe.client.api.worker.JobClient;
import io.camunda.zeebe.spring.client.annotation.JobWorker;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class OcrCheckWorker {

    private static final Logger log =
            LoggerFactory.getLogger(OcrCheckWorker.class);

    private static final class SavedVariablesTypeReference
            extends TypeReference<Map<String, Object>> {
    }

    private static final TypeReference<Map<String, Object>> SAVED_VARIABLES_TYPE =
            new SavedVariablesTypeReference();

    private static final Set<String> REQUIRED_DOCUMENT_TYPES = Set.of(
            "NATIONAL_ID",
            "LABOR_CONTRACT",
            "BANK_STATEMENT",
            "LOAN_APPLICATION"
    );

    private static final Set<String> ALLOWED_STATUSES = Set.of(
            "MISSING",
            "MISSING_BACK_SIDE",
            "PERIOD_GAP",
            "BLURRY",
            "MISSING_SIGNATURE",
            "VALID",
            "PENDING",
            "UNKNOWN"
    );

    private static final Map<String, Integer> STATUS_PRIORITY = Map.of(
            "VALID", 0,
            "PENDING", 1,
            "UNKNOWN", 2,
            "MISSING_SIGNATURE", 3,
            "BLURRY", 4,
            "PERIOD_GAP", 5,
            "MISSING_BACK_SIDE", 6,
            "MISSING", 7
    );

    private final DossierVersionRepository dossierVersionRepository;
    private final OcrAiClient ocrAiClient;
    private final JobClient jobClient;
    private final WorkflowCorrelationRepository workflowCorrelationRepository;
    private final WorkerExecutionLogService workerExecutionLogService;
    private final OcrCompletionService ocrCompletionService;
    private final ObjectMapper objectMapper;
    private ObjectProvider<ApplicationRepository> applicationRepositoryProvider;

    public OcrCheckWorker(
            DossierVersionRepository dossierVersionRepository,
            OcrAiClient ocrAiClient,
            JobClient jobClient,
            WorkflowCorrelationRepository workflowCorrelationRepository,
            WorkerExecutionLogService workerExecutionLogService,
            OcrCompletionService ocrCompletionService,
            ObjectMapper objectMapper
    ) {
        this.dossierVersionRepository = dossierVersionRepository;
        this.ocrAiClient = ocrAiClient;
        this.jobClient = jobClient;
        this.workflowCorrelationRepository = workflowCorrelationRepository;
        this.workerExecutionLogService = workerExecutionLogService;
        this.ocrCompletionService = ocrCompletionService;
        this.objectMapper = objectMapper;
    }

    @Autowired(required = false)
    public void setApplicationRepositoryProvider(ObjectProvider<ApplicationRepository> applicationRepositoryProvider) {
        this.applicationRepositoryProvider = applicationRepositoryProvider;
    }

    @JobWorker(
            type = "ocr-check",
            fetchVariables = {"applicationId", "dossierVersion"},
            autoComplete = false,
            enabled = true
    )
    public void handleOcrCheck(ActivatedJob job) {

        String applicationId;
        int dossierVersion;
        String tenantId;

        /*
         *  STEP 1: Read and validate Camunda variables.
         * Find tenantId through WorkflowCorrelation.
         */
        try {
            Map<String, Object> variables = job.getVariablesAsMap();

            applicationId = (String) variables.get("applicationId");

            Object versionValue = variables.get("dossierVersion");

            if (applicationId == null || applicationId.isBlank()) {
                throw new IllegalArgumentException(
                        "Missing applicationId from Camunda"
                );
            }

            if (!(versionValue instanceof Number)) {
                throw new IllegalArgumentException(
                        "Missing or invalid dossierVersion from Camunda"
                );
            }

            dossierVersion = ((Number) versionValue).intValue();

            if (dossierVersion <= 0) {
                throw new IllegalArgumentException(
                        "dossierVersion must be greater than zero"
                );
            }

            WorkflowCorrelation correlation =
                    workflowCorrelationRepository
                            .findByApplicationIdAndDossierVersion(
                                    applicationId,
                                    dossierVersion
                            )
                            .orElseThrow(() -> new IllegalStateException(
                                    "Workflow correlation not found for applicationId="
                                            + applicationId
                                            + ", dossierVersion="
                                            + dossierVersion
                            ));

            if (correlation.getProcessInstanceKey() == null) {
                throw new IllegalStateException(
                        "Workflow process instance has not been fully correlated yet"
                );
            }

            if (correlation.getState() != WorkflowCorrelation.State.STARTED) {
                throw new IllegalStateException(
                        "Workflow correlation is not in STARTED state"
                );
            }

            if (correlation.getProcessInstanceKey() != job.getProcessInstanceKey()) {
                throw new IllegalStateException(
                        "Process instance key does not match workflow correlation"
                );
            }

            if (!correlation.getProcessId().equals(job.getBpmnProcessId())) {
                throw new IllegalStateException(
                        "BPMN process ID does not match workflow correlation"
                );
            }

            if (!correlation.getProcessDefinitionKey().equals(job.getProcessDefinitionKey())) {
                throw new IllegalStateException(
                        "Process definition key does not match workflow correlation"
                );
            }

            if (!correlation.getProcessDefinitionVersion().equals(
                    job.getProcessDefinitionVersion())) {
                throw new IllegalStateException(
                        "Process definition version does not match workflow correlation"
                );
            }

            String jobTenantId = job.getTenantId() == null
                    ? "<default>"
                    : job.getTenantId();

            if (!correlation.getTenantId().equals(jobTenantId)) {
                throw new IllegalStateException(
                        "Tenant ID does not match workflow correlation"
                );
            }

            tenantId = correlation.getTenantId();

            log.info(
                    "Received OCR job: applicationId={}, dossierVersion={}, tenantId={}, jobKey={}",
                    applicationId,
                    dossierVersion,
                    tenantId,
                    job.getKey()
            );

        } catch (Exception e) {
            failJob(
                    job,
                    Math.max(0, job.getRetries() - 1),
                    e.getMessage(),
                    Duration.ofSeconds(2)
            );
            return;
        }

        /*
         * STEP 2: Claim idempotency before calling Python AI.
         */
        WorkerExecutionLogService.ClaimResult claim;

        try {
            claim = workerExecutionLogService.claim(
                    tenantId,
                    applicationId,
                    dossierVersion,
                    "ocr-check"
            );

        } catch (Exception e) {
            log.error("Could not claim OCR execution", e);

            failJob(
                    job,
                    Math.max(0, job.getRetries() - 1),
                    e.getMessage(),
                    Duration.ofSeconds(2)
            );
            return;
        }

        /*
         * STEP 3: Handle claim result.
         */
        switch (claim.status()) {

            case ALREADY_COMPLETED -> {
                log.info(
                        "OCR already completed. Reusing saved result: {}",
                        claim.idempotencyKey()
                );

                Map<String, Object> savedVariables;

                try {
                    if (claim.resultPayload() == null
                            || claim.resultPayload().isBlank()) {
                        throw new IllegalStateException(
                                "Completed OCR execution has no result payload"
                        );
                    }

                    savedVariables = objectMapper.readValue(
                            claim.resultPayload(),
                            SAVED_VARIABLES_TYPE
                    );

                } catch (Exception e) {
                    log.error(
                            "Could not deserialize completed OCR result",
                            e
                    );

                    failJob(
                            job,
                            0,
                            "Could not deserialize completed OCR result: "
                                    + e.getMessage(),
                            Duration.ZERO
                    );

                    return;
                }

                completeJob(job, savedVariables);

                return;
            }

            case BUSY -> {
                log.info(
                        "OCR execution is currently leased by another worker: {}",
                        claim.idempotencyKey()
                );

                // Do not consume another SQL execution attempt.
                failJob(
                        job,
                        job.getRetries(),
                        "OCR execution is currently being processed by another worker",
                        Duration.ofSeconds(2)
                );

                return;
            }

            case REQUIRES_INTERVENTION -> {
                log.error(
                        "OCR requires manual intervention: {}",
                        claim.idempotencyKey()
                );

                // Retries = 0 makes Zeebe create an incident.
                failJob(
                        job,
                        0,
                        "OCR requires manual intervention after maximum attempts",
                        Duration.ZERO
                );

                return;
            }

            case ACQUIRED -> {
                log.info(
                        "OCR execution lease acquired: {}",
                        claim.idempotencyKey()
                );
            }
        }

        /*
         * STEP 4: Process OCR after acquiring the lease.
         */
        Map<String, Object> dmnVariables;

        try {
            dmnVariables = processOcrCheck(
                    applicationId,
                    dossierVersion,
                    claim.idempotencyKey(),
                    claim.leaseToken()
            );

        } catch (Exception e) {

            String errorMessage = e.getMessage() != null
                    ? e.getMessage()
                    : e.getClass().getSimpleName();

            log.error(
                    "OCR processing failed: applicationId={}, dossierVersion={}",
                    applicationId,
                    dossierVersion,
                    e
            );

            try {
                WorkerExecutionLogService.FailureResult failure =
                        workerExecutionLogService.recordFailure(
                                claim.idempotencyKey(),
                                claim.leaseToken(),
                                errorMessage
                        );

                int remainingRetries = failure.requiresIntervention()
                        ? 0
                        : Math.max(0, job.getRetries() - 1);

                Duration retryDelay = Duration.ofSeconds(2);

                if (failure.nextRetryAt() != null) {
                    retryDelay = Duration.between(
                            Instant.now(),
                            failure.nextRetryAt()
                    );

                    if (retryDelay.isNegative() || retryDelay.isZero()) {
                        retryDelay = Duration.ofSeconds(1);
                    }
                }

                failJob(
                        job,
                        remainingRetries,
                        errorMessage,
                        retryDelay
                );

            } catch (Exception failureException) {
                log.error(
                        "Could not record OCR execution failure",
                        failureException
                );

                failJob(
                        job,
                        0,
                        "Could not record OCR execution failure",
                        Duration.ZERO
                );
            }

            return;
        }

        /*
         * STEP 5: SQL transaction has committed successfully.
         * Only now send Zeebe Complete.
         *
         * If this command fails, do not mark the SQL execution FAILED.
         * Zeebe can redeliver the job and ALREADY_COMPLETED will reuse
         * the saved resultPayload.
         */
        completeJob(job, dmnVariables);
    }

    private Map<String, Object> processOcrCheck(
            String applicationId,
            int dossierVersion,
            String idempotencyKey,
            String leaseToken
    ) {

        DossierVersion version = dossierVersionRepository
                .findByApplicationApplicationIdAndVersionNumber(applicationId, dossierVersion)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Dossier version not found: " + applicationId + ", version " + dossierVersion
                ));

        if (version.hasBlockedInput()) {
            throw new IllegalStateException("INCOMPLETE_INTAKE");
        }
        List<DocumentFile> documents = version.getDocuments();
        if (documents == null || documents.isEmpty()) {
            throw new IllegalArgumentException("No documents found for dossier: " + applicationId);
        }

        List<OcrFileRequest> files = documents.stream()
                .map(document -> new OcrFileRequest(
                        document.getFileId(),
                        document.getFileName(),
                        validateAndGetFilePath(document)
                ))
                .toList();

        OcrAnalyzeRequest request = new OcrAnalyzeRequest(
                applicationId,
                dossierVersion,
                files
        );

        log.info(
                "Prepared OCR request with {} file(s)",
                files.size()
        );

        // Python AI is called only after idempotency claim succeeds.
        OcrAnalyzeResponse response = ocrAiClient.analyze(request);
        if (response == null
                || !applicationId.equals(response.applicationId())
                || dossierVersion != response.dossierVersion()) {
            throw new IllegalStateException("OCR response does not match requested dossier");
        }
        if (response.results() == null || response.results().isEmpty()) {
            throw new IllegalStateException("OCR response contains no file results");
        }

        /*
         * Save OCR results and mark WorkerExecutionLog COMPLETED
         * in the same SQL transaction.
         *
         * DMN variables are built inside the transaction after
         * OCR persistence, so staleReasonCode uses the updated
         * application state.
         */
        Map<String, Object> dmnVariables =
                ocrCompletionService.saveResultsAndComplete(
                        response,
                        applicationId,
                        dossierVersion,
                        idempotencyKey,
                        leaseToken,
                        application -> buildDmnVariables(
                                response,
                                application != null
                                        ? application
                                        : resolveFreshApplication(applicationId, version.getApplication())
                        )
                );

        log.info(
                "OCR processing and SQL completion committed: applicationId={}, dossierVersion={}, resultCount={}",
                applicationId,
                dossierVersion,
                response.results().size()
        );

        log.info("Prepared DMN variables: {}", dmnVariables);

        return dmnVariables;
    }

    private void completeJob(
            ActivatedJob job,
            Map<String, Object> variables
    ) {
        jobClient.newCompleteCommand(job.getKey())
                .variables(variables)
                .send()
                .join();

        log.info(
                "Camunda job completed: jobKey={}",
                job.getKey()
        );
    }

    private void failJob(
            ActivatedJob job,
            int retries,
            String errorMessage,
            Duration retryBackoff
    ) {
        String safeErrorMessage = errorMessage != null
                ? errorMessage
                : "Unknown OCR worker error";

        var command = jobClient.newFailCommand(job.getKey())
                .retries(retries)
                .errorMessage(safeErrorMessage);

        if (retryBackoff != null
                && !retryBackoff.isZero()
                && !retryBackoff.isNegative()) {
            command = command.retryBackoff(retryBackoff);
        }

        command.send().join();

        log.warn(
                "OCR job failed: jobKey={}, retries={}, error={}",
                job.getKey(),
                retries,
                safeErrorMessage
        );
    }

    private Application resolveFreshApplication(String applicationId, Application fallback) {
        ApplicationRepository appRepo = applicationRepositoryProvider != null
                ? applicationRepositoryProvider.getIfAvailable()
                : null;
        if (appRepo != null) {
            return appRepo.findById(applicationId).orElse(fallback);
        }
        return fallback;
    }

    private String validateAndGetFilePath(DocumentFile document) {

        String storagePath = document.getStoragePath();
        if (storagePath == null || storagePath.isBlank()) {
            throw new IllegalArgumentException("Missing storage path for file: " + document.getFileId());
        }

        Path filePath = Path.of(storagePath)
                .toAbsolutePath()
                .normalize();

        if (!Files.isRegularFile(filePath)
                || !Files.isReadable(filePath)) {
            throw new IllegalArgumentException(
                    "Document file does not exist or is not readable: " + document.getFileId()
            );
        }
        DocumentIntegrity.verify(filePath, document.getFileHashSha256());
        return filePath.toString();
    }

    private Map<String, Object> buildDmnVariables(
            OcrAnalyzeResponse response,
            Application application
    ) {
        Map<String, String> documentStatuses = new HashMap<>();

        for (var fileResult : response.results()) {
            if (fileResult == null || fileResult.pages() == null) {
                continue;
            }
            String fileStatus = normalizeStatus(fileResult.fileStatus());
            for (var page : fileResult.pages()) {
                if (page == null || page.documentClass() == null) {
                    continue;
                }
                String documentType = page.documentClass();
                if (!REQUIRED_DOCUMENT_TYPES.contains(documentType)) {
                    continue;
                }
                documentStatuses.merge(documentType, fileStatus, this::selectWorseStatus);
            }
        }

        Map<String, Object> dmnVariables = new HashMap<>();
        dmnVariables.put("nationalIdStatus", documentStatuses.getOrDefault("NATIONAL_ID", "MISSING"));
        dmnVariables.put("laborContractStatus", documentStatuses.getOrDefault("LABOR_CONTRACT", "MISSING"));
        dmnVariables.put("bankStatementStatus", documentStatuses.getOrDefault("BANK_STATEMENT", "MISSING"));
        dmnVariables.put("loanApplicationStatus", documentStatuses.getOrDefault("LOAN_APPLICATION", "MISSING"));

        String staleReasonCode = "NONE";

        if (application != null
                && application.getCompletenessStatus() == CompletenessStatus.STALE
                && application.getStaleReasonCode() != null) {

            staleReasonCode = application.getStaleReasonCode().name();
        }

        dmnVariables.put("staleReasonCode", staleReasonCode);
        return dmnVariables;
    }

    private String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return "PENDING";
        }
        return ALLOWED_STATUSES.contains(status) ? status : "PENDING";
    }

    private String selectWorseStatus(String current, String incoming) {
        int currentRank = STATUS_PRIORITY.getOrDefault(current, 2);
        int incomingRank = STATUS_PRIORITY.getOrDefault(incoming, 2);
        return incomingRank > currentRank ? incoming : current;
    }
}
package com.example.retail_loan_document_completeness_checker.workers;

import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeRequest;
import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeResponse;
import com.example.retail_loan_document_completeness_checker.dto.OcrFileRequest;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.services.OcrAiClient;
import com.example.retail_loan_document_completeness_checker.services.OcrResultPersistenceService;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class OcrCheckWorker {

    private static final Logger log =
            LoggerFactory.getLogger(OcrCheckWorker.class);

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
    private final OcrResultPersistenceService persistenceService;
    private final JobClient jobClient;
    private ObjectProvider<ApplicationRepository> applicationRepositoryProvider;

    public OcrCheckWorker(
            DossierVersionRepository dossierVersionRepository,
            OcrAiClient ocrAiClient,
            OcrResultPersistenceService persistenceService,
            JobClient jobClient
    ) {
        this.dossierVersionRepository = dossierVersionRepository;
        this.ocrAiClient = ocrAiClient;
        this.persistenceService = persistenceService;
        this.jobClient = jobClient;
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
        try {
            processOcrCheck(job);
        } catch (Exception e) {
            int remainingRetries = Math.max(0, job.getRetries() - 1);

            String errorMessage = e.getMessage() != null
                    ? e.getMessage()
                    : e.getClass().getSimpleName();

            log.error(
                    "OCR job failed: jobKey={}, remainingRetries={}",
                    job.getKey(),
                    remainingRetries,
                    e
            );

            jobClient.newFailCommand(job.getKey())
                    .retries(remainingRetries)
                    .errorMessage(errorMessage)
                    .send()
                    .join();
        }
    }

    private void processOcrCheck(ActivatedJob job) {
        Map<String, Object> variables = job.getVariablesAsMap();

        String applicationId = (String) variables.get("applicationId");
        Object versionValue = variables.get("dossierVersion");

        if (applicationId == null || applicationId.isBlank()) {
            throw new IllegalArgumentException("Missing applicationId from Camunda");
        }
        if (!(versionValue instanceof Number)) {
            throw new IllegalArgumentException("Missing or invalid dossierVersion from Camunda");
        }
        int dossierVersion = ((Number) versionValue).intValue();
        if (dossierVersion <= 0) {
            throw new IllegalArgumentException("dossierVersion must be greater than zero");
        }

        log.info(
                "Received OCR job: applicationId={}, dossierVersion={}, jobKey={}",
                applicationId,
                dossierVersion,
                job.getKey()
        );

        DossierVersion version = dossierVersionRepository
                .findByApplicationApplicationIdAndVersionNumber(applicationId, dossierVersion)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Dossier version not found: " + applicationId + ", version " + dossierVersion
                ));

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

        OcrAnalyzeRequest request = new OcrAnalyzeRequest(applicationId, dossierVersion, files);
        log.info("Prepared OCR request with {} file(s)", files.size());

        OcrAnalyzeResponse response = ocrAiClient.analyze(request);
        if (response == null
                || !applicationId.equals(response.applicationId())
                || dossierVersion != response.dossierVersion()) {
            throw new IllegalStateException("OCR response does not match requested dossier");
        }
        if (response.results() == null || response.results().isEmpty()) {
            throw new IllegalStateException("OCR response contains no file results");
        }

        persistenceService.saveResults(response);

        log.info(
                "OCR processing completed: applicationId={}, dossierVersion={}, resultCount={}",
                applicationId,
                dossierVersion,
                response.results().size()
        );

        Application currentApplication = resolveFreshApplication(applicationId, version.getApplication());
        Map<String, Object> dmnVariables = buildDmnVariables(response, currentApplication);

        log.info("Prepared DMN variables: {}", dmnVariables);

        jobClient.newCompleteCommand(job.getKey())
                .variables(dmnVariables)
                .send()
                .join();

        log.info("Camunda job completed: jobKey={}", job.getKey());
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

        Path filePath = Path.of(storagePath).toAbsolutePath().normalize();
        if (!Files.isRegularFile(filePath) || !Files.isReadable(filePath)) {
            throw new IllegalArgumentException(
                    "Document file does not exist or is not readable: " + document.getFileId()
            );
        }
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
        int currentRank = STATUS_PRIORITY.getOrDefault(current, 1);
        int incomingRank = STATUS_PRIORITY.getOrDefault(incoming, 1);
        return incomingRank > currentRank ? incoming : current;
    }
}
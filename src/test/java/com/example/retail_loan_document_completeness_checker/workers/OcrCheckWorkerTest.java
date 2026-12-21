
package com.example.retail_loan_document_completeness_checker.workers;

import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeRequest;
import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeResponse;
import com.example.retail_loan_document_completeness_checker.dto.OcrFileRequest;
import com.example.retail_loan_document_completeness_checker.dto.OcrFileResult;
import com.example.retail_loan_document_completeness_checker.dto.OcrPageResult;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.models.IntakeInventory;
import com.example.retail_loan_document_completeness_checker.models.WorkflowCorrelation;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.WorkflowCorrelationRepository;
import com.example.retail_loan_document_completeness_checker.services.OcrAiClient;
import com.example.retail_loan_document_completeness_checker.services.OcrCompletionService;
import com.example.retail_loan_document_completeness_checker.services.WorkerExecutionLogService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.zeebe.client.api.response.ActivatedJob;
import io.camunda.zeebe.client.api.worker.JobClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OcrCheckWorkerTest {

    private DossierVersionRepository repository;
    private OcrAiClient aiClient;
    private JobClient jobClient;
    private ActivatedJob job;

    private WorkflowCorrelationRepository workflowCorrelationRepository;
    private WorkerExecutionLogService workerExecutionLogService;
    private OcrCompletionService ocrCompletionService;
    private ObjectMapper objectMapper;

    private OcrCheckWorker worker;

    @TempDir
    private Path tempDir;

    @BeforeEach
    void setUp() {

        repository = mock(DossierVersionRepository.class);
        aiClient = mock(OcrAiClient.class);

        jobClient = mock(JobClient.class, RETURNS_DEEP_STUBS);
        job = mock(ActivatedJob.class);

        workflowCorrelationRepository =
                mock(WorkflowCorrelationRepository.class);

        workerExecutionLogService =
                mock(WorkerExecutionLogService.class);

        ocrCompletionService =
                mock(OcrCompletionService.class);

        objectMapper = mock(ObjectMapper.class);

        worker = new OcrCheckWorker(
                repository,
                aiClient,
                jobClient,
                workflowCorrelationRepository,
                workerExecutionLogService,
                ocrCompletionService,
                objectMapper
        );

        when(job.getKey()).thenReturn(123L);
        when(job.getRetries()).thenReturn(3);

        // Thông tin định danh Process Instance giả lập.
        when(job.getProcessInstanceKey()).thenReturn(456L);
        when(job.getBpmnProcessId())
                .thenReturn("retail-loan-document-completeness");
        when(job.getProcessDefinitionKey()).thenReturn(789L);
        when(job.getProcessDefinitionVersion()).thenReturn(2);
        when(job.getTenantId()).thenReturn("TENANT001");

        when(job.getVariablesAsMap()).thenReturn(Map.of(
                "applicationId", "APP001",
                "dossierVersion", 1
        ));

        WorkflowCorrelation correlation = new WorkflowCorrelation();
        correlation.setApplicationId("APP001");
        correlation.setDossierVersion(1);
        correlation.setTenantId("TENANT001");

        // Thông tin correlation phải khớp với ActivatedJob.
        correlation.setProcessInstanceKey(456L);
        correlation.setProcessId("retail-loan-document-completeness");
        correlation.setProcessDefinitionKey(789L);
        correlation.setProcessDefinitionVersion(2);
        correlation.setState(WorkflowCorrelation.State.STARTED);

        when(workflowCorrelationRepository
                .findByApplicationIdAndDossierVersion("APP001", 1L))
                .thenReturn(Optional.of(correlation));

        when(workerExecutionLogService.claim(
                "TENANT001",
                "APP001",
                1L,
                "ocr-check"
        )).thenReturn(acquiredClaim());
    }

    private WorkerExecutionLogService.ClaimResult acquiredClaim() {
        return new WorkerExecutionLogService.ClaimResult(
                WorkerExecutionLogService.ClaimStatus.ACQUIRED,
                "test-idempotency-key",
                "test-lease-token",
                null
        );
    }

    private WorkerExecutionLogService.FailureResult failureResult() {
        return new WorkerExecutionLogService.FailureResult(
                true,
                1,
                Instant.now().plusSeconds(2),
                false
        );
    }

    private void mockCompletion(
            OcrAnalyzeResponse response,
            DossierVersion version
    ) {

        when(ocrCompletionService.saveResultsAndComplete(
                eq(response),
                eq("APP001"),
                eq(1),
                eq("test-idempotency-key"),
                eq("test-lease-token"),
                any()
        )).thenAnswer(invocation -> {

            Function<com.example.retail_loan_document_completeness_checker.models.Application,
                    Map<String, Object>> builder = invocation.getArgument(5);

            return builder.apply(version.getApplication());
        });
    }

    private void mockFailureRecording() {
        when(workerExecutionLogService.recordFailure(
                eq("test-idempotency-key"),
                eq("test-lease-token"),
                anyString()
        )).thenReturn(failureResult());
    }

    @Test
    void shouldProcessOcrAndCompleteCamundaJob() {

        DossierVersion version = createDossierWithDocuments();

        when(repository.findByApplicationApplicationIdAndVersionNumber(
                "APP001", 1
        )).thenReturn(Optional.of(version));

        OcrAnalyzeResponse response = createOcrResponse("PENDING");

        when(aiClient.analyze(any(OcrAnalyzeRequest.class)))
                .thenReturn(response);

        mockCompletion(response, version);

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verify(workflowCorrelationRepository)
                .findByApplicationIdAndDossierVersion("APP001", 1L);

        verify(workerExecutionLogService).claim(
                "TENANT001",
                "APP001",
                1L,
                "ocr-check"
        );

        verify(aiClient).analyze(any(OcrAnalyzeRequest.class));

        verify(ocrCompletionService).saveResultsAndComplete(
                eq(response),
                eq("APP001"),
                eq(1),
                eq("test-idempotency-key"),
                eq("test-lease-token"),
                any()
        );

        verify(jobClient).newCompleteCommand(123L);
    }

    @Test
    void shouldPassPendingStatusesToDmn() {

        DossierVersion version = createDossierWithDocuments();

        when(repository.findByApplicationApplicationIdAndVersionNumber(
                "APP001", 1
        )).thenReturn(Optional.of(version));

        OcrAnalyzeResponse response = createOcrResponse("PENDING");

        when(aiClient.analyze(any(OcrAnalyzeRequest.class)))
                .thenReturn(response);

        mockCompletion(response, version);

        worker.handleOcrCheck(job);

        ArgumentCaptor<Map<String, Object>> captor =
                ArgumentCaptor.forClass(Map.class);

        verify(jobClient.newCompleteCommand(123L))
                .variables(captor.capture());

        Map<String, Object> variables = captor.getValue();

        assertEquals("PENDING", variables.get("nationalIdStatus"));
        assertEquals("PENDING", variables.get("laborContractStatus"));
        assertEquals("PENDING", variables.get("bankStatementStatus"));
        assertEquals("PENDING", variables.get("loanApplicationStatus"));
    }

    @Test
    void shouldRejectMissingApplicationId() {

        when(job.getVariablesAsMap()).thenReturn(Map.of(
                "dossierVersion", 1
        ));

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verifyNoInteractions(repository, aiClient, workerExecutionLogService);

        verify(jobClient).newFailCommand(123L);
        verify(jobClient, never()).newCompleteCommand(anyLong());
    }

    @Test
    void shouldRejectInvalidDossierVersion() {

        when(job.getVariablesAsMap()).thenReturn(Map.of(
                "applicationId", "APP001",
                "dossierVersion", "INVALID"
        ));

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verifyNoInteractions(repository, aiClient, workerExecutionLogService);

        verify(jobClient).newFailCommand(123L);
        verify(jobClient, never()).newCompleteCommand(anyLong());
    }

    @Test
    void shouldRejectMissingWorkflowCorrelation() {

        when(workflowCorrelationRepository
                .findByApplicationIdAndDossierVersion("APP001", 1L))
                .thenReturn(Optional.empty());

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verifyNoInteractions(workerExecutionLogService, aiClient);
        verify(jobClient).newFailCommand(123L);
        verify(jobClient, never()).newCompleteCommand(anyLong());
    }

    @Test
    void shouldRejectDossierVersionNotFound() {

        when(repository.findByApplicationApplicationIdAndVersionNumber(
                "APP001", 1
        )).thenReturn(Optional.empty());

        mockFailureRecording();

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verify(repository).findByApplicationApplicationIdAndVersionNumber(
                "APP001", 1
        );

        verifyNoInteractions(aiClient, ocrCompletionService);

        verify(workerExecutionLogService).recordFailure(
                eq("test-idempotency-key"),
                eq("test-lease-token"),
                anyString()
        );

        verify(jobClient).newFailCommand(123L);
        verify(jobClient, never()).newCompleteCommand(anyLong());
    }

    @Test
    void refusesRedeliveredJobForQuarantinedBatchBeforeCallingAi() {
        var version = createDossierWithDocuments();
        version.setIntakeInventory(new IntakeInventory("batch", 2, 1, java.util.List.of(
                new IntakeInventory.Item("U01", "RECEIVED", null, "SERVER", "good"),
                new IntakeInventory.Item("U02", "QUARANTINED", "SCAN_UNAVAILABLE", "SERVER", null))));
        when(repository.findByApplicationApplicationIdAndVersionNumber("APP001", 1))
                .thenReturn(Optional.of(version));
        mockFailureRecording();
        worker.handleOcrCheck(job);
        verifyNoInteractions(aiClient, ocrCompletionService);
        verify(jobClient).newFailCommand(123L);
        verify(jobClient, never()).newCompleteCommand(anyLong());
    }

    @Test
    void changedBytesDoNotReachOcr() throws IOException {
        var version = createDossierWithDocuments();
        Files.writeString(Path.of(version.getDocuments().get(0).getStoragePath()), "changed");
        when(repository.findByApplicationApplicationIdAndVersionNumber("APP001", 1))
                .thenReturn(Optional.of(version));
        mockFailureRecording();
        worker.handleOcrCheck(job);
        verifyNoInteractions(aiClient, ocrCompletionService);
        verify(jobClient).newFailCommand(123L);
    }

    @Test
    void shouldRejectDossierWithNoDocuments() {

        DossierVersion version = new DossierVersion();
        version.setVersionNumber(1);

        when(repository.findByApplicationApplicationIdAndVersionNumber(
                "APP001", 1
        )).thenReturn(Optional.of(version));

        mockFailureRecording();

        assertTrue(version.getDocuments().isEmpty());

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verify(repository).findByApplicationApplicationIdAndVersionNumber(
                "APP001", 1
        );

        verifyNoInteractions(aiClient, ocrCompletionService);

        verify(workerExecutionLogService).recordFailure(
                eq("test-idempotency-key"),
                eq("test-lease-token"),
                anyString()
        );

        verify(jobClient).newFailCommand(123L);
        verify(jobClient, never()).newCompleteCommand(anyLong());
    }

    @Test
    void shouldNotCallAiWhenDocumentFileDoesNotExist() {

        DossierVersion version = new DossierVersion();
        version.setVersionNumber(1);

        DocumentFile missingDocument = new DocumentFile();
        missingDocument.setFileId("FILE_MISSING");
        missingDocument.setFileName("missing.pdf");
        missingDocument.setStoragePath(
                tempDir.resolve("missing.pdf").toString()
        );

        version.addDocument(missingDocument);

        when(repository.findByApplicationApplicationIdAndVersionNumber(
                "APP001", 1
        )).thenReturn(Optional.of(version));

        mockFailureRecording();

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verify(repository).findByApplicationApplicationIdAndVersionNumber(
                "APP001", 1
        );

        verifyNoInteractions(aiClient, ocrCompletionService);

        verify(workerExecutionLogService).recordFailure(
                eq("test-idempotency-key"),
                eq("test-lease-token"),
                anyString()
        );

        verify(jobClient).newFailCommand(123L);
        verify(jobClient, never()).newCompleteCommand(anyLong());
    }

    @Test
    void shouldUseOnlyDocumentsFromRequestedDossierVersion() {

        DossierVersion version1 = new DossierVersion();
        version1.setVersionNumber(1);
        version1.addDocument(
                createDocument("FILE_V1", "version1.pdf")
        );

        DossierVersion version2 = new DossierVersion();
        version2.setVersionNumber(2);
        version2.addDocument(
                createDocument("FILE_V2", "version2.pdf")
        );

        when(job.getVariablesAsMap()).thenReturn(Map.of(
                "applicationId", "APP001",
                "dossierVersion", 2
        ));

        when(workflowCorrelationRepository
                .findByApplicationIdAndDossierVersion("APP001", 2L))
                .thenReturn(Optional.of(createCorrelation(2)));

        when(workerExecutionLogService.claim(
                "TENANT001",
                "APP001",
                2L,
                "ocr-check"
        )).thenReturn(new WorkerExecutionLogService.ClaimResult(
                WorkerExecutionLogService.ClaimStatus.ACQUIRED,
                "test-key-v2",
                "test-token-v2",
                null
        ));

        when(repository.findByApplicationApplicationIdAndVersionNumber(
                "APP001", 2
        )).thenReturn(Optional.of(version2));

        OcrAnalyzeResponse response = new OcrAnalyzeResponse(
                "APP001",
                2,
                List.of(
                        createFileResult(
                                "FILE_V2",
                                "NATIONAL_ID",
                                "PENDING"
                        )
                )
        );

        when(aiClient.analyze(any(OcrAnalyzeRequest.class)))
                .thenReturn(response);

        when(ocrCompletionService.saveResultsAndComplete(
                eq(response),
                eq("APP001"),
                eq(2),
                eq("test-key-v2"),
                eq("test-token-v2"),
                any()
        )).thenAnswer(invocation -> {

            Function<com.example.retail_loan_document_completeness_checker.models.Application,
                    Map<String, Object>> builder = invocation.getArgument(5);

            return builder.apply(version2.getApplication());
        });

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        ArgumentCaptor<OcrAnalyzeRequest> requestCaptor =
                ArgumentCaptor.forClass(OcrAnalyzeRequest.class);

        verify(aiClient).analyze(requestCaptor.capture());

        OcrAnalyzeRequest request = requestCaptor.getValue();

        assertEquals("APP001", request.applicationId());
        assertEquals(2, request.dossierVersion());

        assertEquals(
                List.of("FILE_V2"),
                request.files()
                        .stream()
                        .map(OcrFileRequest::fileId)
                        .toList()
        );

        assertEquals(
                version2.getDocuments().get(0).getStoragePath(),
                request.files().get(0).filePath()
        );

        verify(repository).findByApplicationApplicationIdAndVersionNumber(
                "APP001", 2
        );

        verify(repository, never())
                .findByApplicationApplicationIdAndVersionNumber(
                        "APP001", 1
                );

        verify(jobClient).newCompleteCommand(123L);
    }

    @Test
    void shouldNotCompleteJobWhenPythonApiFails() {

        DossierVersion version = createDossierWithDocuments();

        when(repository.findByApplicationApplicationIdAndVersionNumber(
                "APP001", 1
        )).thenReturn(Optional.of(version));

        when(aiClient.analyze(any(OcrAnalyzeRequest.class)))
                .thenThrow(new RuntimeException("Python API unavailable"));

        mockFailureRecording();

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verifyNoInteractions(ocrCompletionService);

        verify(workerExecutionLogService).recordFailure(
                eq("test-idempotency-key"),
                eq("test-lease-token"),
                contains("Python API unavailable")
        );

        verify(jobClient).newFailCommand(123L);
        verify(jobClient, never()).newCompleteCommand(anyLong());
    }

    @Test
    void shouldRejectResponseForDifferentApplication() {

        DossierVersion version = createDossierWithDocuments();

        when(repository.findByApplicationApplicationIdAndVersionNumber(
                "APP001", 1
        )).thenReturn(Optional.of(version));

        OcrAnalyzeResponse wrongResponse = new OcrAnalyzeResponse(
                "APP999",
                1,
                List.of()
        );

        when(aiClient.analyze(any(OcrAnalyzeRequest.class)))
                .thenReturn(wrongResponse);

        mockFailureRecording();

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verifyNoInteractions(ocrCompletionService);

        verify(workerExecutionLogService).recordFailure(
                eq("test-idempotency-key"),
                eq("test-lease-token"),
                contains("OCR response does not match")
        );

        verify(jobClient).newFailCommand(123L);
        verify(jobClient, never()).newCompleteCommand(anyLong());
    }

    @Test
    void shouldReuseCommittedResultWhenCamundaCompleteFailsAndJobIsRedelivered()
            throws Exception {

        DossierVersion version = createDossierWithDocuments();

        when(repository.findByApplicationApplicationIdAndVersionNumber(
                "APP001", 1
        )).thenReturn(Optional.of(version));

        OcrAnalyzeResponse response = createOcrResponse("VALID");

        when(aiClient.analyze(any(OcrAnalyzeRequest.class)))
                .thenReturn(response);

        mockCompletion(response, version);

        String savedPayload = """
                {
                    "nationalIdStatus": "VALID",
                    "laborContractStatus": "VALID",
                    "bankStatementStatus": "VALID",
                    "loanApplicationStatus": "VALID",
                    "staleReasonCode": "NONE"
                }
                """;

        Map<String, Object> savedVariables = Map.of(
                "nationalIdStatus", "VALID",
                "laborContractStatus", "VALID",
                "bankStatementStatus", "VALID",
                "loanApplicationStatus", "VALID",
                "staleReasonCode", "NONE"
        );

        when(workerExecutionLogService.claim(
                "TENANT001",
                "APP001",
                1L,
                "ocr-check"
        )).thenReturn(
                acquiredClaim(),
                new WorkerExecutionLogService.ClaimResult(
                        WorkerExecutionLogService.ClaimStatus.ALREADY_COMPLETED,
                        "test-idempotency-key",
                        null,
                        savedPayload
                )
        );

        when(objectMapper.readValue(
                eq(savedPayload),
                any(TypeReference.class)
        )).thenReturn(savedVariables);

        when(jobClient.newCompleteCommand(123L)
                .variables(anyMap())
                .send()
                .join())
                .thenThrow(new RuntimeException("Zeebe network unavailable"))
                .thenReturn(null);

        assertThrows(
                RuntimeException.class,
                () -> worker.handleOcrCheck(job)
        );

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verify(aiClient, times(1)).analyze(any(OcrAnalyzeRequest.class));

        verify(ocrCompletionService, times(1)).saveResultsAndComplete(
                eq(response),
                eq("APP001"),
                eq(1),
                eq("test-idempotency-key"),
                eq("test-lease-token"),
                any()
        );

        verify(workerExecutionLogService, times(2)).claim(
                "TENANT001",
                "APP001",
                1L,
                "ocr-check"
        );

        verify(workerExecutionLogService, never())
                .recordFailure(anyString(), anyString(), anyString());

        verify(jobClient, times(3)).newCompleteCommand(123L);

        verify(objectMapper).readValue(
                eq(savedPayload),
                any(TypeReference.class)
        );
    }

    @Test
    void shouldNotFailJobWhenCompleteFailsForAlreadyCompletedExecution()
            throws Exception {

        String savedPayload = """
            {
                "nationalIdStatus": "VALID",
                "laborContractStatus": "VALID",
                "bankStatementStatus": "VALID",
                "loanApplicationStatus": "VALID",
                "staleReasonCode": "NONE"
            }
            """;

        Map<String, Object> savedVariables = Map.of(
                "nationalIdStatus", "VALID",
                "laborContractStatus", "VALID",
                "bankStatementStatus", "VALID",
                "loanApplicationStatus", "VALID",
                "staleReasonCode", "NONE"
        );

        when(workerExecutionLogService.claim(
                "TENANT001",
                "APP001",
                1L,
                "ocr-check"
        )).thenReturn(new WorkerExecutionLogService.ClaimResult(
                WorkerExecutionLogService.ClaimStatus.ALREADY_COMPLETED,
                "test-idempotency-key",
                null,
                savedPayload
        ));

        when(objectMapper.readValue(
                eq(savedPayload),
                any(TypeReference.class)
        )).thenReturn(savedVariables);

        when(jobClient.newCompleteCommand(123L)
                .variables(anyMap())
                .send()
                .join())
                .thenThrow(new RuntimeException("Zeebe network unavailable"));

        assertThrows(
                RuntimeException.class,
                () -> worker.handleOcrCheck(job)
        );

        verifyNoInteractions(aiClient, repository, ocrCompletionService);

        verify(workerExecutionLogService, never())
                .recordFailure(anyString(), anyString(), anyString());

        verify(jobClient, times(2)).newCompleteCommand(123L);

        verify(jobClient, never()).newFailCommand(123L);
    }


    @Test
    void shouldNotCallAiWhenExecutionIsAlreadyCompleted() throws Exception {

        String savedPayload = """
                {
                    "nationalIdStatus": "VALID",
                    "laborContractStatus": "VALID",
                    "bankStatementStatus": "VALID",
                    "loanApplicationStatus": "VALID",
                    "staleReasonCode": "NONE"
                }
                """;

        when(workerExecutionLogService.claim(
                "TENANT001",
                "APP001",
                1L,
                "ocr-check"
        )).thenReturn(new WorkerExecutionLogService.ClaimResult(
                WorkerExecutionLogService.ClaimStatus.ALREADY_COMPLETED,
                "test-idempotency-key",
                null,
                savedPayload
        ));

        Map<String, Object> savedVariables = Map.of(
                "nationalIdStatus", "VALID",
                "laborContractStatus", "VALID",
                "bankStatementStatus", "VALID",
                "loanApplicationStatus", "VALID",
                "staleReasonCode", "NONE"
        );

        when(objectMapper.readValue(
                eq(savedPayload),
                any(TypeReference.class)
        )).thenReturn(savedVariables);

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verifyNoInteractions(aiClient, repository, ocrCompletionService);

        verify(jobClient).newCompleteCommand(123L);
    }

    @Test
    void shouldNotCallAiWhenExecutionIsBusy() {

        when(workerExecutionLogService.claim(
                "TENANT001",
                "APP001",
                1L,
                "ocr-check"
        )).thenReturn(new WorkerExecutionLogService.ClaimResult(
                WorkerExecutionLogService.ClaimStatus.BUSY,
                "test-idempotency-key",
                null,
                null
        ));

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verifyNoInteractions(aiClient, repository, ocrCompletionService);

        verify(jobClient).newFailCommand(123L);
        verify(jobClient, never()).newCompleteCommand(anyLong());
    }

    @Test
    void shouldCreateIncidentWhenInterventionIsRequired() {

        when(workerExecutionLogService.claim(
                "TENANT001",
                "APP001",
                1L,
                "ocr-check"
        )).thenReturn(new WorkerExecutionLogService.ClaimResult(
                WorkerExecutionLogService.ClaimStatus.REQUIRES_INTERVENTION,
                "test-idempotency-key",
                null,
                null
        ));

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verifyNoInteractions(aiClient, repository, ocrCompletionService);

        verify(jobClient).newFailCommand(123L);
        verify(jobClient, never()).newCompleteCommand(anyLong());
    }

    private WorkflowCorrelation createCorrelation(long version) {

        WorkflowCorrelation correlation = new WorkflowCorrelation();
        correlation.setApplicationId("APP001");
        correlation.setDossierVersion(version);
        correlation.setTenantId("TENANT001");

        // Đồng bộ thông tin với ActivatedJob trong setUp().
        correlation.setProcessInstanceKey(456L);
        correlation.setProcessId("retail-loan-document-completeness");
        correlation.setProcessDefinitionKey(789L);
        correlation.setProcessDefinitionVersion(2);
        correlation.setState(WorkflowCorrelation.State.STARTED);

        return correlation;
    }

    private DossierVersion createDossierWithDocuments() {

        DossierVersion version = new DossierVersion();
        version.setVersionNumber(1);

        version.addDocument(createDocument("FILE001", "cccd.pdf"));
        version.addDocument(createDocument("FILE002", "contract.pdf"));
        version.addDocument(createDocument("FILE003", "bank.pdf"));
        version.addDocument(createDocument("FILE004", "application.pdf"));

        return version;
    }

    private DocumentFile createDocument(
            String fileId,
            String fileName
    ) {

        Path filePath = tempDir.resolve(fileName);

        try {
            Files.writeString(filePath, "Test document content");
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }

        DocumentFile document = new DocumentFile();
        document.setFileId(fileId);
        document.setFileName(fileName);
        document.setStoragePath(filePath.toString());
        document.setFileHashSha256("9a5736fd6959125e54440ffd943f934a2daf0cdc3632d314dd2f374a06e21092");

        return document;
    }

    private OcrAnalyzeResponse createOcrResponse(String status) {

        return new OcrAnalyzeResponse(
                "APP001",
                1,
                List.of(
                        createFileResult("FILE001", "NATIONAL_ID", status),
                        createFileResult("FILE002", "LABOR_CONTRACT", status),
                        createFileResult("FILE003", "BANK_STATEMENT", status),
                        createFileResult("FILE004", "LOAN_APPLICATION", status)
                )
        );
    }

    private OcrFileResult createFileResult(
            String fileId,
            String documentClass,
            String status
    ) {

        OcrPageResult page = new OcrPageResult(
                1,
                documentClass,
                0.95,
                List.of("test"),
                true,
                false
        );

        return new OcrFileResult(
                fileId,
                fileId + ".pdf",
                "test-sha256",
                status,
                null,
                1,
                "Document detected",
                List.of(page),
                null
        );
    }
}


package com.example.retail_loan_document_completeness_checker.workers;

import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeRequest;
import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeResponse;
import com.example.retail_loan_document_completeness_checker.dto.OcrFileRequest;
import com.example.retail_loan_document_completeness_checker.dto.OcrFileResult;
import com.example.retail_loan_document_completeness_checker.dto.OcrPageResult;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.services.OcrAiClient;
import com.example.retail_loan_document_completeness_checker.services.OcrResultPersistenceService;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

class OcrCheckWorkerTest {

    private DossierVersionRepository repository;
    private OcrAiClient aiClient;
    private OcrResultPersistenceService persistenceService;
    private JobClient jobClient;
    private ActivatedJob job;
    private OcrCheckWorker worker;

    @TempDir
    private Path tempDir;

    @BeforeEach
    void setUp() {
        repository = mock(DossierVersionRepository.class);
        aiClient = mock(OcrAiClient.class);
        persistenceService = mock(OcrResultPersistenceService.class);

        jobClient = mock(JobClient.class, RETURNS_DEEP_STUBS);
        job = mock(ActivatedJob.class);

        worker = new OcrCheckWorker(
                repository,
                aiClient,
                persistenceService,
                jobClient
        );

        when(job.getKey()).thenReturn(123L);

        when(job.getVariablesAsMap()).thenReturn(Map.of(
                "applicationId", "APP001",
                "dossierVersion", 1
        ));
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

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verify(aiClient).analyze(any(OcrAnalyzeRequest.class));
        verify(persistenceService).saveResults(response);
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

        worker.handleOcrCheck(job);

        @SuppressWarnings("unchecked")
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
    void shouldMergeUnknownStatusWithoutNullPointerException() {
        DossierVersion version = createDossierWithDocuments();
        when(repository.findByApplicationApplicationIdAndVersionNumber("APP001", 1))
                .thenReturn(Optional.of(version));

        OcrAnalyzeResponse response = new OcrAnalyzeResponse(
                "APP001",
                1,
                List.of(
                        createFileResult("FILE001", "NATIONAL_ID", "VALID"),
                        createFileResult("FILE002", "NATIONAL_ID", "UNKNOWN"),
                        createFileResult("FILE003", "BANK_STATEMENT", "UNKNOWN"),
                        createFileResult("FILE004", "BANK_STATEMENT", "PERIOD_GAP")
                )
        );
        when(aiClient.analyze(any(OcrAnalyzeRequest.class))).thenReturn(response);

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(jobClient.newCompleteCommand(123L)).variables(captor.capture());

        Map<String, Object> variables = captor.getValue();
        assertEquals("UNKNOWN", variables.get("nationalIdStatus"));
        assertEquals("PERIOD_GAP", variables.get("bankStatementStatus"));
        assertEquals("MISSING", variables.get("laborContractStatus"));
        assertEquals("MISSING", variables.get("loanApplicationStatus"));
    }

    @Test
    void shouldRejectMissingApplicationId() {

        when(job.getVariablesAsMap()).thenReturn(Map.of(
                "dossierVersion", 1
        ));

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verifyNoInteractions(repository, aiClient, persistenceService);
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

        verifyNoInteractions(repository, aiClient, persistenceService);
        verify(jobClient).newFailCommand(123L);
        verify(jobClient, never()).newCompleteCommand(anyLong());
    }

    @Test
    void shouldRejectDossierVersionNotFound() {

        when(repository.findByApplicationApplicationIdAndVersionNumber(
                "APP001", 1
        )).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verifyNoInteractions(aiClient, persistenceService);
        verify(jobClient).newFailCommand(123L);
        verify(jobClient, never()).newCompleteCommand(anyLong());
    }

    @Test
    void shouldRejectDossierWithNoDocuments() {

        DossierVersion version = new DossierVersion();
        version.setVersionNumber(1);

        when(repository.findByApplicationApplicationIdAndVersionNumber(
                "APP001", 1
        )).thenReturn(Optional.of(version));

        assertTrue(version.getDocuments().isEmpty());

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verify(repository).findByApplicationApplicationIdAndVersionNumber(
                "APP001", 1
        );

        verifyNoInteractions(aiClient, persistenceService);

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

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verify(repository).findByApplicationApplicationIdAndVersionNumber(
                "APP001", 1
        );
        verifyNoInteractions(aiClient, persistenceService);
        verify(jobClient).newFailCommand(123L);
        verify(jobClient, never()).newCompleteCommand(anyLong());
    }

    @Test
    void shouldUseOnlyDocumentsFromRequestedDossierVersion() {

        // Tạo hồ sơ phiên bản 1 với tài liệu riêng.
        DossierVersion version1 = new DossierVersion();
        version1.setVersionNumber(1);
        version1.addDocument(
                createDocument("FILE_V1", "version1.pdf")
        );

        // Tạo hồ sơ phiên bản 2 với tài liệu riêng.
        DossierVersion version2 = new DossierVersion();
        version2.setVersionNumber(2);
        version2.addDocument(
                createDocument("FILE_V2", "version2.pdf")
        );

        // Camunda yêu cầu xử lý phiên bản 2.
        when(job.getVariablesAsMap()).thenReturn(Map.of(
                "applicationId", "APP001",
                "dossierVersion", 2
        ));

        // Repository trả về đúng hồ sơ phiên bản 2.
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

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        // Bắt request gửi sang Python AI.
        ArgumentCaptor<OcrAnalyzeRequest> requestCaptor =
                ArgumentCaptor.forClass(OcrAnalyzeRequest.class);

        verify(aiClient).analyze(requestCaptor.capture());

        OcrAnalyzeRequest request = requestCaptor.getValue();

        // Kiểm tra đúng mã hồ sơ và phiên bản được yêu cầu.
        assertEquals("APP001", request.applicationId());
        assertEquals(2, request.dossierVersion());

        // Chỉ FILE_V2 được gửi sang AI, không được gửi FILE_V1.
        assertEquals(
                List.of("FILE_V2"),
                request.files()
                        .stream()
                        .map(OcrFileRequest::fileId)
                        .toList()
        );

        // Kiểm tra đường dẫn gửi sang AI thuộc đúng tài liệu phiên bản 2.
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

        verify(persistenceService).saveResults(response);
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

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verifyNoInteractions(persistenceService);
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

        assertDoesNotThrow(() -> worker.handleOcrCheck(job));

        verifyNoInteractions(persistenceService);
        verify(jobClient).newFailCommand(123L);
        verify(jobClient, never()).newCompleteCommand(anyLong());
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

package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeResponse;
import com.example.retail_loan_document_completeness_checker.dto.OcrFileResult;
import com.example.retail_loan_document_completeness_checker.dto.OcrPageResult;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.CompletenessResult;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DocStatus;
import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class OcrResultPersistenceService {

    private static final Logger log = LoggerFactory.getLogger(OcrResultPersistenceService.class);

    private final DossierVersionRepository dossierVersionRepository;
    private ApplicationRepository applicationRepository;

    public OcrResultPersistenceService(
            DossierVersionRepository dossierVersionRepository
    ) {
        this.dossierVersionRepository = dossierVersionRepository;
    }

    @Autowired(required = false)
    public void setApplicationRepository(ApplicationRepository applicationRepository) {
        this.applicationRepository = applicationRepository;
    }

    @Transactional
    public void saveResults(OcrAnalyzeResponse response) {

        // 1. Validate response
        if (response == null) {
            throw new IllegalArgumentException("OCR response must not be null");
        }

        if (response.applicationId() == null
                || response.applicationId().isBlank()) {
            throw new IllegalArgumentException("Application ID must not be blank");
        }

        if (response.dossierVersion() <= 0) {
            throw new IllegalArgumentException("Dossier version must be positive");
        }

        if (response.results() == null || response.results().isEmpty()) {
            throw new IllegalArgumentException("OCR results must not be empty");
        }

        // 2. Find dossier version
        DossierVersion version = dossierVersionRepository
                .findByApplicationApplicationIdAndVersionNumber(
                        response.applicationId(),
                        response.dossierVersion()
                )
                .orElseThrow(() -> new IllegalArgumentException(
                        "Dossier version not found: "
                                + response.applicationId()
                                + ", version "
                                + response.dossierVersion()
                ));

        if (version.hasBlockedInput()) {
            throw new IllegalStateException("INCOMPLETE_INTAKE");
        }
        if (version.getDocuments() == null
                || version.getDocuments().isEmpty()) {
            throw new IllegalArgumentException(
                    "Dossier version has no documents"
            );
        }

        // 3. Build expected document map
        Map<String, DocumentFile> expectedDocuments =
                new LinkedHashMap<>();

        for (DocumentFile document : version.getDocuments()) {

            if (document == null
                    || document.getFileId() == null
                    || document.getFileId().isBlank()) {
                throw new IllegalArgumentException(
                        "Dossier contains a document with invalid file ID"
                );
            }

            if (expectedDocuments.putIfAbsent(
                    document.getFileId(), document
            ) != null) {
                throw new IllegalArgumentException(
                        "Duplicate document in dossier: "
                                + document.getFileId()
                );
            }
        }

        // 4. Validate and prepare all OCR results before updating entities
        Map<String, PreparedFileResult> preparedResults =
                new LinkedHashMap<>();

        for (OcrFileResult fileResult : response.results()) {

            if (fileResult == null
                    || fileResult.fileId() == null
                    || fileResult.fileId().isBlank()) {
                throw new IllegalArgumentException(
                        "OCR result contains an invalid file ID"
                );
            }

            String fileId = fileResult.fileId();

            DocumentFile document = expectedDocuments.get(fileId);

            if (document == null) {
                throw new IllegalArgumentException(
                        "Document does not belong to dossier: " + fileId
                );
            }

            if (document.getFileHashSha256() != null
                    && !document.getFileHashSha256().equalsIgnoreCase(fileResult.sha256())) {
                throw new IllegalArgumentException("OCR response does not match the stored document");
            }
            if (preparedResults.containsKey(fileId)) {
                throw new IllegalArgumentException(
                        "Duplicate OCR result for file: " + fileId
                );
            }

            if (fileResult.error() != null
                    && !fileResult.error().isBlank()) {
                throw new IllegalStateException(
                        "OCR processing failed for file "
                                + fileId
                );
            }

            List<OcrPageResult> pages = fileResult.pages();

            if (pages == null || pages.isEmpty()) {
                throw new IllegalArgumentException(
                        "OCR returned no pages for file: " + fileId
                );
            }

            if (pages.stream().anyMatch(page -> page == null)) {
                throw new IllegalArgumentException(
                        "OCR returned a null page for file: " + fileId
                );
            }

            // Parse file-level status
            if (fileResult.fileStatus() == null
                    || fileResult.fileStatus().isBlank()) {
                throw new IllegalArgumentException(
                        "OCR fileStatus must not be blank"
                );
            }

            DocStatus fileStatus;
            try {
                fileStatus = DocStatus.valueOf(fileResult.fileStatus());
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException(
                        "Unsupported OCR fileStatus: "
                                + fileResult.fileStatus(),
                        ex
                );
            }

            // Determine document type from page classifications
            Set<DocType> documentTypes = pages.stream()
                    .map(OcrPageResult::documentClass)
                    .filter(value -> value != null && !value.isBlank())
                    .map(DocType::fromValue)
                    .filter(type -> type != DocType.UNKNOWN)
                    .collect(Collectors.toSet());

            DocType docType = documentTypes.size() == 1
                    ? documentTypes.iterator().next()
                    : DocType.UNKNOWN;

            preparedResults.put(
                    fileId,
                    new PreparedFileResult(
                            document,
                            fileResult,
                            fileStatus,
                            docType
                    )
            );
        }

        // 5. Ensure every dossier document has an OCR result
        if (!preparedResults.keySet().equals(expectedDocuments.keySet())) {

            throw new IllegalArgumentException(
                    "OCR results do not cover all dossier documents. "
                            + "Expected: " + expectedDocuments.keySet()
                            + ", received: " + preparedResults.keySet()
            );
        }

        // Khóa Application và kiểm tra version mới nhất trước khi ghi kết quả OCR
        boolean isLatestVersion = dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(response.applicationId())
                .map(latest -> latest.getVersionNumber() == response.dossierVersion())
                .orElse(true);

        Application application = resolveApplication(response.applicationId(), version.getApplication());
        if (application != null
                && isLatestVersion
                && application.getCompletenessStatus() == CompletenessStatus.READY_FOR_CREDIT_REVIEW) {
            log.warn(
                    "Skipped OCR overwrite because dossier {} v{} is already READY_FOR_CREDIT_REVIEW",
                    response.applicationId(),
                    response.dossierVersion()
            );
            return;
        }

        // 6. All validations passed. Now update documents and save page results.
        boolean allFilesPassedAi = true;

        for (PreparedFileResult prepared : preparedResults.values()) {

            DocumentFile document = prepared.document();
            OcrFileResult fileResult = prepared.fileResult();

            if (prepared.status() != DocStatus.VALID) {
                allFilesPassedAi = false;
            }

            if (document.getFileHashSha256() == null && fileResult.sha256() != null
                    && !fileResult.sha256().isBlank()) {
                document.setFileHashSha256(fileResult.sha256());
            }

            document.setPageCount(fileResult.pages().size());
            document.setDocType(prepared.docType());
            document.setStatus(prepared.status());
            document.setMissingPeriod(fileResult.missingPeriod());
            int filePageAnchor = fileResult.pageAnchor() != null
                    && fileResult.pageAnchor() > 0
                    ? fileResult.pageAnchor()
                    : fileResult.pages().stream()
                    .map(OcrPageResult::pageAnchor)
                    .filter(anchor -> anchor != null && anchor > 0)
                    .findFirst()
                    .orElse(1);
            document.setPageAnchor(filePageAnchor);

            // Remove old page results
            document.getCompletenessResults().clear();

            // Save new page results
            for (OcrPageResult page : fileResult.pages()) {

                CompletenessResult result = new CompletenessResult();

                result.setResultId(UUID.randomUUID().toString());
                result.setStatus(prepared.status());
                result.setReason(fileResult.reason());
                result.setMissingPeriod(fileResult.missingPeriod());
                result.setPageAnchor(page.pageAnchor());
                result.setDocumentClass(page.documentClass());
                result.setConfidence(page.confidence());

                result.setMatchedKeywords(
                        page.matchedKeywords() == null
                                ? null
                                : String.join(
                                ", ",
                                page.matchedKeywords()
                        )
                );

                result.setOcrUsed(page.ocrUsed());
                result.setNeedsReview(page.needsReview());
                result.setCreatedAt(Instant.now());
                result.setDocumentFile(document);

                document.getCompletenessResults().add(result);
            }
        }

        // Gỡ cơ chế tự động hợp thức hóa kết quả AI; giữ nguyên STALE/READY_FOR_CREDIT_REVIEW và bỏ qua job của version cũ.
        if (application != null && isLatestVersion) {
            application.setAiAutoApproveBlocked(Boolean.TRUE);
            CompletenessStatus currentStatus = application.getCompletenessStatus();
            if (currentStatus == CompletenessStatus.STALE) {
                log.info(
                        "Preserved STALE status for dossier {} after OCR completed on v{}",
                        response.applicationId(),
                        response.dossierVersion()
                );
            } else if (currentStatus != CompletenessStatus.READY_FOR_CREDIT_REVIEW) {
                application.setCompletenessStatus(
                        allFilesPassedAi ? CompletenessStatus.REVIEW_NEEDED : CompletenessStatus.INCOMPLETE
                );
            }
            if (applicationRepository != null) {
                applicationRepository.save(application);
            }
        } else if (application != null) {
            log.info(
                    "Skipped updating application status for outdated OCR job: {} v{}",
                    response.applicationId(),
                    response.dossierVersion()
            );
        }
    }

    private Application resolveApplication(String applicationId, Application fallback) {
        if (applicationRepository != null) {
            return applicationRepository.findByIdForUpdate(applicationId).orElse(fallback);
        }
        return fallback;
    }

    private record PreparedFileResult(
            DocumentFile document,
            OcrFileResult fileResult,
            DocStatus status,
            DocType docType
    ) {}
}
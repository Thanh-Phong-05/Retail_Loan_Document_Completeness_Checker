
package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.DocumentResponse;
import com.example.retail_loan_document_completeness_checker.dto.DossierResponse;
import com.example.retail_loan_document_completeness_checker.dto.UploadDossierRequest;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.models.CompletenessResult;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DocStatus;
import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DocumentFileRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DossierPersistenceServiceTest {

    @Test
    void saveUploadSetsInitialStatusToIncompleteInsteadOfReviewNeeded() {
        ApplicationRepository applicationRepository = mock(ApplicationRepository.class);
        DossierVersionRepository dossierVersionRepository = mock(DossierVersionRepository.class);
        AuditLogRepository auditLogRepository = mock(AuditLogRepository.class);
        DocumentFileRepository documentFileRepository = mock(DocumentFileRepository.class);

        DossierPersistenceService service = new DossierPersistenceService(
                applicationRepository,
                dossierVersionRepository,
                auditLogRepository,
                documentFileRepository
        );

        when(applicationRepository.findByIdForUpdate("APP-100"))
                .thenReturn(Optional.empty());

        when(dossierVersionRepository.findFirstByApplicationApplicationIdOrderByVersionNumberDesc("APP-100"))
                .thenReturn(Optional.empty());

        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        when(auditLogRepository.save(any(AuditLog.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        StoredFile storedFile = mock(StoredFile.class);

        when(storedFile.fileId()).thenReturn("FILE-100");
        when(storedFile.originalFileName()).thenReturn("cccd.pdf");
        when(storedFile.storedFileName()).thenReturn("stored-cccd.pdf");
        when(storedFile.storagePath()).thenReturn(Path.of("uploads/APP-100/stored-cccd.pdf"));
        when(storedFile.contentType()).thenReturn("application/pdf");
        when(storedFile.fileSize()).thenReturn(1024L);
        when(storedFile.sha256()).thenReturn("hash100");

        UploadDossierRequest request = new UploadDossierRequest(
                "APP-100",
                "UNSECURED_SALARIED_LOAN",
                "Le Trong Phuc"
        );

        DossierResponse response = service.saveUpload(request, List.of(storedFile));

        assertNotEquals(CompletenessStatus.REVIEW_NEEDED, response.completenessStatus());
        assertEquals(CompletenessStatus.INCOMPLETE, response.completenessStatus());
        assertEquals(1, response.documents().size());

        DocumentResponse doc = response.documents().get(0);

        assertEquals(DocStatus.PENDING, doc.status());
        assertNull(doc.reason());
    }

    @Test
    void getLatestIncludesMappedReasonInDocumentResponse() {
        ApplicationRepository applicationRepository = mock(ApplicationRepository.class);
        DossierVersionRepository dossierVersionRepository = mock(DossierVersionRepository.class);
        AuditLogRepository auditLogRepository = mock(AuditLogRepository.class);
        DocumentFileRepository documentFileRepository = mock(DocumentFileRepository.class);

        DossierPersistenceService service = new DossierPersistenceService(
                applicationRepository,
                dossierVersionRepository,
                auditLogRepository,
                documentFileRepository
        );

        Application application = new Application();
        application.setApplicationId("APP-101");
        application.setProductType("UNSECURED_SALARIED_LOAN");
        application.setApplicantName("Le Trong Phuc");
        application.setSubmissionDate(LocalDate.of(2026, 12, 2));
        application.setCompletenessStatus(CompletenessStatus.REVIEW_NEEDED);

        DossierVersion version = new DossierVersion();
        version.setDossierVersionId("VER-101");
        version.setVersionNumber(1);
        version.setCreatedAt(Instant.parse("2026-12-02T10:00:00Z"));

        DocumentFile document = new DocumentFile();
        document.setFileId("FILE-101");
        document.setDocType(DocType.NATIONAL_ID);
        document.setFileName("cccd.pdf");
        document.setStoredFileName("stored-cccd.pdf");
        document.setStoragePath("uploads/APP-101/stored-cccd.pdf");
        document.setContentType("application/pdf");
        document.setFileSize(2048L);
        document.setFileHashSha256("hash101");
        document.setStatus(DocStatus.MISSING_BACK_SIDE);
        document.setPageCount(1);
        document.setPageAnchor(1);

        CompletenessResult result = new CompletenessResult();
        result.setResultId("RES-101");
        result.setStatus(DocStatus.MISSING_BACK_SIDE);
        result.setReason("Missing back side of National ID");
        result.setCreatedAt(Instant.now());
        result.setDocumentFile(document);

        document.getCompletenessResults().add(result);

        version.addDocument(document);
        application.addDossierVersion(version);

        when(applicationRepository.findById("APP-101"))
                .thenReturn(Optional.of(application));

        when(dossierVersionRepository.findFirstByApplicationApplicationIdOrderByVersionNumberDesc("APP-101"))
                .thenReturn(Optional.of(version));

        DossierResponse response = service.getLatest("APP-101");

        assertEquals(1, response.documents().size());
        assertEquals(DocStatus.MISSING_BACK_SIDE, response.documents().get(0).status());
        assertEquals(
                "Missing back side of National ID",
                response.documents().get(0).reason()
        );
    }

    @Test
    void getAllLatestFiltersByApplicantNameAndReturnsOnlyLatestVersions() {
        ApplicationRepository applicationRepository = mock(ApplicationRepository.class);
        DossierVersionRepository dossierVersionRepository = mock(DossierVersionRepository.class);
        AuditLogRepository auditLogRepository = mock(AuditLogRepository.class);
        DocumentFileRepository documentFileRepository = mock(DocumentFileRepository.class);

        DossierPersistenceService service = new DossierPersistenceService(
                applicationRepository,
                dossierVersionRepository,
                auditLogRepository,
                documentFileRepository
        );

        Application application = new Application();
        application.setApplicationId("APP-200");
        application.setProductType("UNSECURED_SALARIED_LOAN");
        application.setApplicantName("Le Trong Phuc");
        application.setSubmissionDate(LocalDate.of(2026, 12, 3));
        application.setCompletenessStatus(CompletenessStatus.INCOMPLETE);

        DossierVersion latestVersion = new DossierVersion();
        latestVersion.setDossierVersionId("VER-202");
        latestVersion.setVersionNumber(2);
        latestVersion.setCreatedAt(Instant.parse("2026-12-03T08:00:00Z"));

        application.addDossierVersion(latestVersion);

        when(dossierVersionRepository.findLatestVisible(
                "LENDER_DEFAULT",
                null,
                "Phuc",
                Pageable.unpaged()
        )).thenReturn(List.of(latestVersion));

        var actor = new UsernamePasswordAuthenticationToken(
                "staff",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_REVIEWER"))
        );

        List<DossierResponse> results = service.getAllLatest(
                "  Phuc  ",
                actor,
                Pageable.unpaged()
        );

        assertEquals(1, results.size());
        assertEquals("APP-200", results.get(0).applicationId());
        assertEquals("Le Trong Phuc", results.get(0).applicantName());
        assertEquals(2, results.get(0).version());
    }

    @Test
    void getAllLatestReturnsEmptyListWhenNoApplicationsExist() {
        ApplicationRepository applicationRepository = mock(ApplicationRepository.class);
        DossierVersionRepository dossierVersionRepository = mock(DossierVersionRepository.class);
        AuditLogRepository auditLogRepository = mock(AuditLogRepository.class);
        DocumentFileRepository documentFileRepository = mock(DocumentFileRepository.class);

        DossierPersistenceService service = new DossierPersistenceService(
                applicationRepository,
                dossierVersionRepository,
                auditLogRepository,
                documentFileRepository
        );

        when(dossierVersionRepository.findLatestVisible(
                "LENDER_DEFAULT",
                "owner",
                null,
                Pageable.unpaged()
        )).thenReturn(List.of());

        var actor = new UsernamePasswordAuthenticationToken(
                "owner",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))
        );

        List<DossierResponse> results = service.getAllLatest(
                null,
                actor,
                Pageable.unpaged()
        );

        assertEquals(0, results.size());
    }
}

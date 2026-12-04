package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DocStatus;
import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class DatabaseConfirmReviewFactsSourceTests {

    @Mock
    ApplicationRepository applicationRepository;

    @Mock
    DossierVersionRepository dossierVersionRepository;

    private final ConfirmEligibilityService eligibilityService = new ConfirmEligibilityService();

    @Test
    void returnsEligibleWhenAllDocumentsAreClassifiedAndValid() {
        Application application = application("APP-100");
        DossierVersion version = version(application, 1);
        version.addDocument(document("FILE-1", DocType.NATIONAL_ID, DocStatus.VALID));
        version.addDocument(document("FILE-2", DocType.BANK_STATEMENT, DocStatus.VALID));
        stubCurrent(application, version);

        DatabaseConfirmReviewFactsSource source =
                new DatabaseConfirmReviewFactsSource(applicationRepository, dossierVersionRepository);
        var facts = source.read("APP-100", 1L);

        assertThat(facts).isNotNull();
        var versionFacts = new ConfirmEligibilityService.VersionFacts("APP-100", 1L, 1L, facts.evaluationVersion());
        assertThat(eligibilityService.evaluate(versionFacts, facts.snapshot(), facts.checklist()))
                .isEqualTo(ConfirmEligibilityService.Decision.ELIGIBLE);
    }

    @Test
    void returnsNotEligibleWhenDocumentIsStillPendingOrUnknown() {
        Application application = application("APP-101");
        DossierVersion version = version(application, 1);
        version.addDocument(document("FILE-1", DocType.UNKNOWN, DocStatus.PENDING));
        stubCurrent(application, version);

        DatabaseConfirmReviewFactsSource source =
                new DatabaseConfirmReviewFactsSource(applicationRepository, dossierVersionRepository);
        var facts = source.read("APP-101", 1L);

        var versionFacts = new ConfirmEligibilityService.VersionFacts("APP-101", 1L, 1L, facts.evaluationVersion());
        assertThat(eligibilityService.evaluate(versionFacts, facts.snapshot(), facts.checklist()))
                .isEqualTo(ConfirmEligibilityService.Decision.NOT_ELIGIBLE);
    }

    @Test
    void returnsNotEligibleWhenDocumentHasValidationDefect() {
        Application application = application("APP-102");
        DossierVersion version = version(application, 1);
        version.addDocument(document("FILE-1", DocType.NATIONAL_ID, DocStatus.BLURRY));
        stubCurrent(application, version);

        DatabaseConfirmReviewFactsSource source =
                new DatabaseConfirmReviewFactsSource(applicationRepository, dossierVersionRepository);
        var facts = source.read("APP-102", 1L);

        var versionFacts = new ConfirmEligibilityService.VersionFacts("APP-102", 1L, 1L, facts.evaluationVersion());
        assertThat(eligibilityService.evaluate(versionFacts, facts.snapshot(), facts.checklist()))
                .isEqualTo(ConfirmEligibilityService.Decision.NOT_ELIGIBLE);
    }

    @Test
    void returnsNotEligibleWhenDossierHasNoDocuments() {
        Application application = application("APP-103");
        DossierVersion version = version(application, 1);
        stubCurrent(application, version);

        DatabaseConfirmReviewFactsSource source =
                new DatabaseConfirmReviewFactsSource(applicationRepository, dossierVersionRepository);
        var facts = source.read("APP-103", 1L);

        var versionFacts = new ConfirmEligibilityService.VersionFacts("APP-103", 1L, 1L, facts.evaluationVersion());
        assertThat(eligibilityService.evaluate(versionFacts, facts.snapshot(), facts.checklist()))
                .isEqualTo(ConfirmEligibilityService.Decision.NOT_ELIGIBLE);
    }

    @Test
    void returnsNullWhenApplicationDoesNotExist() {
        given(applicationRepository.findById("MISSING")).willReturn(Optional.empty());

        DatabaseConfirmReviewFactsSource source =
                new DatabaseConfirmReviewFactsSource(applicationRepository, dossierVersionRepository);

        assertThat(source.read("MISSING", 1L)).isNull();
    }

    private void stubCurrent(Application application, DossierVersion version) {
        given(applicationRepository.findById(application.getApplicationId())).willReturn(Optional.of(application));
        given(dossierVersionRepository.findFirstByApplicationApplicationIdOrderByVersionNumberDesc(application.getApplicationId()))
                .willReturn(Optional.of(version));
    }

    private static Application application(String id) {
        Application application = new Application();
        application.setApplicationId(id);
        application.setProductType("UNSECURED_SALARIED_LOAN");
        application.setApplicantName("Le Trong Phuc");
        application.setCompletenessStatus(CompletenessStatus.REVIEW_NEEDED);
        return application;
    }

    private static DossierVersion version(Application application, int number) {
        DossierVersion version = new DossierVersion();
        version.setDossierVersionId("VER-" + number);
        version.setVersionNumber(number);
        version.setCreatedAt(Instant.now().minusSeconds(30));
        application.addDossierVersion(version);
        return version;
    }

    private static DocumentFile document(String fileId, DocType docType, DocStatus status) {
        DocumentFile file = new DocumentFile();
        file.setFileId(fileId);
        file.setDocType(docType);
        file.setFileName(fileId + ".pdf");
        file.setStoredFileName(fileId + ".pdf");
        file.setStoragePath("uploads/" + fileId + ".pdf");
        file.setContentType("application/pdf");
        file.setFileSize(1024);
        file.setFileHashSha256("a".repeat(64));
        file.setStatus(status);
        return file;
    }
}
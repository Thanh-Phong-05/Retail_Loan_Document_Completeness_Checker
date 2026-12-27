package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DocStatus;
import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import com.example.retail_loan_document_completeness_checker.models.DossierSnapshot;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.models.ExtractedFieldVerification;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierSnapshotRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ExceptionRequestRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ExtractedFieldVerificationRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

@ExtendWith(MockitoExtension.class)
class DatabaseConfirmReviewFactsSourceTests {

    @Mock
    ApplicationRepository applicationRepository;

    @Mock
    DossierVersionRepository dossierVersionRepository;

    private final ConfirmEligibilityService eligibilityService = new ConfirmEligibilityService();

    @Test
    @SuppressWarnings("unchecked")
    void returnsEligibleWhenAllDocumentsAreClassifiedAndValid() {
        Application application = application("APP-100");
        DossierVersion version = version(application, 1);
        DocumentFile doc1 = document("FILE-1", DocType.NATIONAL_ID, DocStatus.VALID);
        doc1.setReviewerDecision("ACCEPTED");
        DocumentFile doc2 = document("FILE-2", DocType.BANK_STATEMENT, DocStatus.VALID);
        doc2.setReviewerDecision("ACCEPTED");
        version.addDocument(doc1);
        version.addDocument(doc2);
        addAccepted(version, DocType.LABOR_CONTRACT, DocType.LOAN_APPLICATION);
        stubCurrent(application, version);

        ExtractedFieldVerification field = new ExtractedFieldVerification();
        field.setFieldVerificationId("FV-1");
        field.setApplicationId("APP-100");
        field.setDossierVersion(1);
        field.setLenderId("LENDER_DEFAULT");
        field.setFieldKey("id_number");
        field.setRawValue("079099001234");
        field.setNormalizedValue("079099001234");
        field.setVerifiedValue("079099001234");
        field.setVerificationStatus("VERIFIED");
        field.setVerifiedBy("reviewer");
        field.setVerifiedAt(Instant.now());

        var computed = DossierSnapshotService.computeSnapshot(application, version, List.of(field));
        DossierSnapshot snapshot = new DossierSnapshot();
        snapshot.setLenderId("LENDER_DEFAULT");
        snapshot.setStatus("SEALED");
        snapshot.setSnapshotSha256(computed.snapshotSha256());

        ExtractedFieldVerificationRepository fieldRepo = mock(ExtractedFieldVerificationRepository.class);
        DossierSnapshotRepository snapshotRepo = mock(DossierSnapshotRepository.class);
        ExceptionRequestRepository exceptionRepo = mock(ExceptionRequestRepository.class);
        ObjectProvider<ExtractedFieldVerificationRepository> fieldProvider = mock(ObjectProvider.class);
        ObjectProvider<DossierSnapshotRepository> snapshotProvider = mock(ObjectProvider.class);
        ObjectProvider<ExceptionRequestRepository> exceptionProvider = mock(ObjectProvider.class);

        given(fieldProvider.getIfAvailable()).willReturn(fieldRepo);
        given(snapshotProvider.getIfAvailable()).willReturn(snapshotRepo);
        given(exceptionProvider.getIfAvailable()).willReturn(exceptionRepo);
        given(fieldRepo.findByApplicationIdAndDossierVersionOrderByPageNumberAscFieldKeyAsc("APP-100", 1))
                .willReturn(List.of(field));
        given(snapshotRepo.findByApplicationIdAndDossierVersion("APP-100", 1))
                .willReturn(Optional.of(snapshot));
        given(exceptionRepo.existsByApplicationIdAndDossierVersionAndStatus("APP-100", 1, "PENDING_APPROVAL"))
                .willReturn(false);

        DatabaseConfirmReviewFactsSource source = new DatabaseConfirmReviewFactsSource(
                applicationRepository, dossierVersionRepository, fieldProvider, snapshotProvider, exceptionProvider);
        var facts = source.read("APP-100", 1L);

        assertThat(facts).isNotNull();
        var versionFacts = new ConfirmEligibilityService.VersionFacts("APP-100", 1L, 1L, facts.evaluationVersion());
        assertThat(eligibilityService.evaluate(versionFacts, facts.snapshot(), facts.checklist()))
                .isEqualTo(ConfirmEligibilityService.Decision.ELIGIBLE);
    }

    @Test
    @SuppressWarnings("unchecked")
    void returnsEligibleWhenPendingDocumentIsManuallyClassifiedAndAccepted() {
        Application application = application("APP-152");
        DossierVersion version = version(application, 1);
        DocumentFile doc = document("FILE-1", DocType.UNKNOWN, DocStatus.PENDING);
        doc.setReviewerOverrideDocType(DocType.NATIONAL_ID);
        doc.setReviewerDecision("ACCEPTED");
        version.addDocument(doc);
        addAccepted(version, DocType.LABOR_CONTRACT, DocType.BANK_STATEMENT, DocType.LOAN_APPLICATION);
        stubCurrent(application, version);

        ExtractedFieldVerification field = new ExtractedFieldVerification();
        field.setFieldVerificationId("FV-1");
        field.setApplicationId("APP-152");
        field.setDossierVersion(1);
        field.setLenderId("LENDER_DEFAULT");
        field.setFieldKey("id_number");
        field.setRawValue("079099001234");
        field.setNormalizedValue("079099001234");
        field.setVerifiedValue("079099001234");
        field.setVerificationStatus("VERIFIED");
        field.setVerifiedBy("reviewer");
        field.setVerifiedAt(Instant.now());

        var computed = DossierSnapshotService.computeSnapshot(application, version, List.of(field));
        DossierSnapshot snapshot = new DossierSnapshot();
        snapshot.setLenderId("LENDER_DEFAULT");
        snapshot.setStatus("SEALED");
        snapshot.setSnapshotSha256(computed.snapshotSha256());

        ExtractedFieldVerificationRepository fieldRepo = mock(ExtractedFieldVerificationRepository.class);
        DossierSnapshotRepository snapshotRepo = mock(DossierSnapshotRepository.class);
        ExceptionRequestRepository exceptionRepo = mock(ExceptionRequestRepository.class);
        ObjectProvider<ExtractedFieldVerificationRepository> fieldProvider = mock(ObjectProvider.class);
        ObjectProvider<DossierSnapshotRepository> snapshotProvider = mock(ObjectProvider.class);
        ObjectProvider<ExceptionRequestRepository> exceptionProvider = mock(ObjectProvider.class);

        given(fieldProvider.getIfAvailable()).willReturn(fieldRepo);
        given(snapshotProvider.getIfAvailable()).willReturn(snapshotRepo);
        given(exceptionProvider.getIfAvailable()).willReturn(exceptionRepo);
        given(fieldRepo.findByApplicationIdAndDossierVersionOrderByPageNumberAscFieldKeyAsc("APP-152", 1))
                .willReturn(List.of(field));
        given(snapshotRepo.findByApplicationIdAndDossierVersion("APP-152", 1))
                .willReturn(Optional.of(snapshot));
        given(exceptionRepo.existsByApplicationIdAndDossierVersionAndStatus("APP-152", 1, "PENDING_APPROVAL"))
                .willReturn(false);

        DatabaseConfirmReviewFactsSource source = new DatabaseConfirmReviewFactsSource(
                applicationRepository, dossierVersionRepository, fieldProvider, snapshotProvider, exceptionProvider);
        var facts = source.read("APP-152", 1L);

        assertThat(facts).isNotNull();
        assertThat(facts.snapshot().manifestProcessingComplete()).isTrue();
        var versionFacts = new ConfirmEligibilityService.VersionFacts("APP-152", 1L, 1L, facts.evaluationVersion());
        assertThat(eligibilityService.evaluate(versionFacts, facts.snapshot(), facts.checklist()))
                .isEqualTo(ConfirmEligibilityService.Decision.ELIGIBLE);
    }

    @Test
    void returnsNotEligibleWhenPendingDocumentIsAcceptedWithoutClassification() {
        Application application = application("APP-153");
        DossierVersion version = version(application, 1);
        DocumentFile doc = document("FILE-1", DocType.UNKNOWN, DocStatus.PENDING);
        doc.setReviewerDecision("ACCEPTED");
        version.addDocument(doc);
        stubCurrent(application, version);

        DatabaseConfirmReviewFactsSource source =
                new DatabaseConfirmReviewFactsSource(applicationRepository, dossierVersionRepository);
        var facts = source.read("APP-153", 1L);

        assertThat(facts).isNotNull();
        assertThat(facts.snapshot().manifestProcessingComplete()).isFalse();
        var versionFacts = new ConfirmEligibilityService.VersionFacts("APP-153", 1L, 1L, facts.evaluationVersion());
        assertThat(eligibilityService.evaluate(versionFacts, facts.snapshot(), facts.checklist()))
                .isEqualTo(ConfirmEligibilityService.Decision.NOT_ELIGIBLE);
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

    @ParameterizedTest
    @EnumSource(value = DocType.class, names = {"NATIONAL_ID", "LABOR_CONTRACT", "BANK_STATEMENT", "LOAN_APPLICATION"})
    void blocksMissingGroupEvenWithAllSubmittedDocumentsApproved(DocType missing) {
        Application app = application("APP-MISSING");
        DossierVersion version = version(app, 1);
        for (DocType type : List.of(DocType.NATIONAL_ID, DocType.LABOR_CONTRACT,
                DocType.BANK_STATEMENT, DocType.LOAN_APPLICATION)) {
            if (type != missing) addAccepted(version, type);
        }
        assertBlocked(app, version, missing.name());
    }

    @Test
    void overrideCreatingDuplicateGroupDoesNotSatisfyContract() {
        Application app = application("APP-DUPLICATE");
        DossierVersion version = fullVersion(app);
        version.getDocuments().stream().filter(d -> d.getDocType() == DocType.LABOR_CONTRACT)
                .findFirst().orElseThrow().setReviewerOverrideDocType(DocType.BANK_STATEMENT);
        assertBlocked(app, version, "LABOR_CONTRACT");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "UNKNOWN", " unknown ", "AUTO_LOAN"})
    void blocksUnresolvedProduct(String product) {
        Application app = application("APP-PRODUCT");
        app.setProductType(product);
        assertBlocked(app, fullVersion(app), "sản phẩm");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "UNKNOWN", " unknown "})
    void blocksUnresolvedApplicant(String name) {
        Application app = application("APP-NAME");
        app.setApplicantName(name);
        assertBlocked(app, fullVersion(app), "người nộp");
    }

    private void assertBlocked(Application app, DossierVersion version, String reason) {
        stubCurrent(app, version);
        var source = new DatabaseConfirmReviewFactsSource(applicationRepository, dossierVersionRepository);
        var facts = source.read(app.getApplicationId(), 1L);
        var versions = new ConfirmEligibilityService.VersionFacts(app.getApplicationId(), 1L, 1L, 1L);
        // Isolate checklist failures from the independent verification and sealing gates.
        var s = facts.snapshot();
        var sealed = new ConfirmEligibilityService.SnapshotFacts(s.applicationId(), s.dossierVersion(),
                s.manifestHash(), s.contextVersion(), s.importTime(), s.asOf(), s.evidenceValidUntil(),
                s.manifestProcessingComplete(), true, true, s.noKnownSourceChange());
        assertThat(eligibilityService.evaluate(versions, sealed, facts.checklist()))
                .isEqualTo(ConfirmEligibilityService.Decision.NOT_ELIGIBLE);
        assertThat(eligibilityService.explainNotEligible(versions, sealed, facts.checklist())).contains(reason);
    }

    private static DossierVersion fullVersion(Application app) {
        DossierVersion version = version(app, 1);
        addAccepted(version, DocType.NATIONAL_ID, DocType.LABOR_CONTRACT,
                DocType.BANK_STATEMENT, DocType.LOAN_APPLICATION);
        return version;
    }

    private static void addAccepted(DossierVersion version, DocType... types) {
        for (DocType type : types) {
            DocumentFile doc = document("FILE-" + type, type, DocStatus.VALID);
            doc.setReviewerDecision("ACCEPTED");
            version.addDocument(doc);
        }
    }

    private void stubCurrent(Application application, DossierVersion version) {
        given(applicationRepository.findById(application.getApplicationId())).willReturn(Optional.of(application));
        given(dossierVersionRepository.findFirstByApplicationApplicationIdOrderByVersionNumberDesc(application.getApplicationId()))
                .willReturn(Optional.of(version));
    }

    private static Application application(String id) {
        Application application = new Application();
        application.setApplicationId(id);
        application.setLenderId("LENDER_DEFAULT");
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

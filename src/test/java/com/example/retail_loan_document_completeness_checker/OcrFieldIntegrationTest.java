package com.example.retail_loan_document_completeness_checker;

import com.example.retail_loan_document_completeness_checker.dto.OcrAnalyzeResponse;
import com.example.retail_loan_document_completeness_checker.models.*;
import com.example.retail_loan_document_completeness_checker.repositories.*;
import com.example.retail_loan_document_completeness_checker.security.LenderContextResolver;
import com.example.retail_loan_document_completeness_checker.services.FieldVerificationService;
import com.example.retail_loan_document_completeness_checker.services.OcrResultPersistenceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class OcrFieldIntegrationTest {
    private static final String PAYLOAD = """
            {"applicationId":"A","dossierVersion":1,"results":[
              {"fileId":"F1","fileStatus":"VALID","sha256":"abc",
               "pages":[{"pageAnchor":1,"documentClass":"NATIONAL_ID"},
                        {"pageAnchor":2,"documentClass":"LOAN_APPLICATION"}],
               "segments":[
                 {"pageStart":1,"pageEnd":1,"documentClass":"NATIONAL_ID","fields":[
                   {"field":"full_name","pageAnchor":1,"raw_value":"A","normalized_value":"A",
                    "verified_value":"forged","confidence":0.9}]},
                 {"pageStart":2,"pageEnd":2,"documentClass":"LOAN_APPLICATION","fields":[
                   {"field":"full_name","pageAnchor":2,"raw_value":null,"normalized_value":null},
                   {"field":"loan_amount","pageAnchor":2,"raw_value":"1,000","normalized_value":1000}]}]},
              {"fileId":"F2","fileStatus":"VALID","sha256":"def",
               "pages":[{"pageAnchor":1,"documentClass":"LABOR_CONTRACT"}],
               "segments":[{"pageStart":1,"pageEnd":1,"documentClass":"LABOR_CONTRACT","fields":[
                 {"field":"full_name","pageAnchor":1,"raw_value":"B","normalized_value":"B"}]}]}
            ]}
            """;
    private final Application app = new Application();
    private final DossierVersion version = new DossierVersion();
    private final DossierVersionRepository versions = mock(DossierVersionRepository.class);
    private final DossierSnapshotRepository snapshots = mock(DossierSnapshotRepository.class);
    private final Map<String, ExtractedFieldVerification> rows = new LinkedHashMap<>();
    private OcrResultPersistenceService persistence;

    @BeforeEach
    void setup() {
        var apps = mock(ApplicationRepository.class);
        var repo = mock(ExtractedFieldVerificationRepository.class);
        app.setApplicationId("A");
        app.setLenderId("BANK_1");
        version.setVersionNumber(1);
        app.addDossierVersion(version);
        for (String id : new String[]{"F1", "F2"}) {
            var file = new DocumentFile();
            file.setFileId(id);
            file.setFileHashSha256(id.equals("F1") ? "abc" : "def");
            version.addDocument(file);
        }
        when(apps.findByIdForUpdate("A")).thenReturn(Optional.of(app));
        when(versions.findByApplicationApplicationIdAndVersionNumber("A", 1)).thenReturn(Optional.of(version));
        when(versions.findFirstByApplicationApplicationIdOrderByVersionNumberDesc("A")).thenReturn(Optional.of(version));
        when(repo.findByApplicationIdAndDossierVersionAndFieldKey(eq("A"), eq(1), anyString()))
                .thenAnswer(call -> Optional.ofNullable(rows.get(call.getArgument(2, String.class))));
        when(repo.save(any())).thenAnswer(call -> {
            var row = call.getArgument(0, ExtractedFieldVerification.class);
            rows.put(row.getFieldKey(), row);
            return row;
        });
        var service = new FieldVerificationService(apps, versions, repo, mock(AuditLogRepository.class),
                new LenderContextResolver());
        persistence = new OcrResultPersistenceService(versions, apps, service, snapshots);
    }

    private void apply(String payload) {
        persistence.saveResults(JsonMapper.builder().build().readValue(payload, OcrAnalyzeResponse.class));
    }

    @Test
    void preservesOccurrencesNullsAmountsAndSourceWithoutTrustingMachineVerification() {
        apply(PAYLOAD);
        assertThat(rows).containsOnlyKeys("full_name@F1:1", "full_name@F1:2", "loan_amount@F1:2", "full_name@F2:1");
        assertThat(rows.values()).allSatisfy(row -> {
            assertThat(row.getLenderId()).isEqualTo("BANK_1");
            assertThat(row.getVerifiedValue()).isNull();
            assertThat(row.getVerificationStatus()).isEqualTo("UNVERIFIED");
        });
        assertThat(rows.get("full_name@F1:2").getRawValue()).isNull();
        assertThat(rows.get("full_name@F1:2").getPageNumber()).isEqualTo(2);
        assertThat(rows.get("loan_amount@F1:2").getRawValue()).isEqualTo("1,000");
        assertThat(rows.get("loan_amount@F1:2").getNormalizedValue()).isEqualTo("1000");
        assertThat(rows.get("full_name@F2:1").getFileId()).isEqualTo("F2");
        assertThat(rows.get("full_name@F1:1").getConfidence()).isEqualTo(0.9);
    }

    @Test
    void redeliveryNeverErasesAReview() {
        apply(PAYLOAD);
        var field = rows.get("full_name@F1:1");
        field.setVerifiedValue("Staff");
        field.setVerificationStatus("MODIFIED");
        var originalTime = field.getUpdatedAt();
        apply(PAYLOAD);
        assertThat(rows).hasSize(4);
        assertThat(field.getUpdatedAt()).isEqualTo(originalTime);
        assertThatThrownBy(() -> apply(PAYLOAD.replace("0.9", "0.5"))).isInstanceOf(IllegalArgumentException.class);
        assertThat(field.getVerifiedValue()).isEqualTo("Staff");
        assertThat(field.getVerificationStatus()).isEqualTo("MODIFIED");
    }

    @Test
    void malformedPayloadCannotPartiallyClassifyOrSaveFields() {
        for (String invalid : new String[]{PAYLOAD.replace("def", "bad"), PAYLOAD.replace("0.9", "1.1"),
                PAYLOAD.replace("loan_amount", "full_name"), PAYLOAD.replace("pageEnd\":2", "pageEnd\":1")}) {
            assertThatThrownBy(() -> apply(invalid)).isInstanceOf(IllegalArgumentException.class);
            assertThat(rows).isEmpty();
            assertThat(version.getDocuments().get(0).getCompletenessResults()).isEmpty();
        }
    }

    @Test
    void ignoresLateResultsForProtectedVersions() {
        app.setCompletenessStatus(CompletenessStatus.STALE);
        apply(PAYLOAD);
        app.setCompletenessStatus(CompletenessStatus.READY_FOR_CREDIT_REVIEW);
        apply(PAYLOAD);
        app.setCompletenessStatus(CompletenessStatus.INCOMPLETE);
        var next = new DossierVersion();
        next.setVersionNumber(2);
        when(versions.findFirstByApplicationApplicationIdOrderByVersionNumberDesc("A")).thenReturn(Optional.of(next));
        apply(PAYLOAD);
        when(versions.findFirstByApplicationApplicationIdOrderByVersionNumberDesc("A")).thenReturn(Optional.of(version));
        when(snapshots.findByApplicationIdAndDossierVersion("A", 1)).thenReturn(Optional.of(mock(DossierSnapshot.class)));
        apply(PAYLOAD);
        assertThat(rows).isEmpty();
        assertThat(version.getDocuments().get(0).getCompletenessResults()).isEmpty();
    }
}

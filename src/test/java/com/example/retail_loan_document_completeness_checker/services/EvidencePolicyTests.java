package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.models.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class EvidencePolicyTests {
    private static final String BINDING = "BANK_A;SALARY;LAB-1;NATIONAL_ID=ID;LABOR_CONTRACT=JOB;"
            + "BANK_STATEMENT=PAY;LOAN_APPLICATION=APP";

    @Test
    void mappingRequiresAnExplicitMatchingLenderAndProduct() {
        Application app = new Application();
        app.setProductType("SALARY");
        app.setLenderId("BANK_B");
        assertThat(EvidencePolicy.read(BINDING, app)).isEqualTo(EvidencePolicy.ABSENT);
        app.setLenderId("BANK_A");
        assertThat(EvidencePolicy.read(null, app).version()).isNull();
        var policy = EvidencePolicy.read(BINDING, app);
        assertThat(policy.version()).isEqualTo("LAB-1");
        assertThat(policy.requirementId(DocType.BANK_STATEMENT)).isEqualTo("PAY");
        assertThat(policy.requirementId(DocType.UNKNOWN)).isNull();
        assertThat(policy.requirementId(null)).isNull();
        app.setProductType("OTHER");
        assertThat(EvidencePolicy.read(BINDING, app)).isEqualTo(EvidencePolicy.ABSENT);
        assertThatThrownBy(() -> EvidencePolicy.read(BINDING.replace("=PAY","=JOB"), app))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void policyChangesAffectSealsButLegacySnapshotsRemainRepeatable() {
        Application app = new Application();
        app.setApplicationId("SAMPLE");
        app.setLenderId("BANK_A");
        DossierVersion version = new DossierVersion();
        version.setVersionNumber(1);
        var legacy = DossierSnapshotService.computeSnapshot(app, version, List.of()).snapshotSha256();
        version.setEvidencePolicy(BINDING);
        var first = DossierSnapshotService.computeSnapshot(app, version, List.of()).snapshotSha256();
        version.setEvidencePolicy(BINDING.replace("LAB-1","LAB-2"));
        assertThat(DossierSnapshotService.computeSnapshot(app, version, List.of()).snapshotSha256())
                .isNotEqualTo(first).isNotEqualTo(legacy);
        version.setEvidencePolicy(null);
        assertThat(DossierSnapshotService.computeSnapshot(app, version, List.of()).snapshotSha256()).isEqualTo(legacy);
    }

    @Test
    void linksAreLocalAndOnlyReferToKnownPages() {
        DocumentFile file = new DocumentFile();
        file.setFileId("file-1");
        file.setPageCount(2);
        file.setPageAnchor(2);
        assertThat(EvidenceExportService.pageLink("APP-1", file)).isEqualTo("/api/v1/dossiers/APP-1/files/file-1/content#page=2");
        assertThat(EvidenceExportService.pageLink("APP-***", file)).isNull();
        file.setPageAnchor(3);
        assertThat(EvidenceExportService.pageLink("APP-1", file)).isNull();
        file.setPageAnchor(0);
        assertThat(EvidenceExportService.pageLink("APP-1", file)).isNull();
        file.setPageAnchor(1);
        file.setFileId("../file");
        assertThat(EvidenceExportService.pageLink("APP-1", file)).isNull();
    }
}

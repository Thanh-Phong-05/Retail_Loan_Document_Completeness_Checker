package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.ConfirmDossierRequest;
import com.example.retail_loan_document_completeness_checker.dto.DecisionHistoryItem;
import com.example.retail_loan_document_completeness_checker.dto.MarkStaleRequest;
import com.example.retail_loan_document_completeness_checker.dto.ReopenReviewRequest;
import com.example.retail_loan_document_completeness_checker.dto.StaleStatusResponse;
import com.example.retail_loan_document_completeness_checker.dto.UploadDossierRequest;
import com.example.retail_loan_document_completeness_checker.exceptions.ConfirmException;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierFileAccessException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DecisionHistory;
import com.example.retail_loan_document_completeness_checker.models.DecisionType;
import com.example.retail_loan_document_completeness_checker.models.StaleReasonCode;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DecisionHistoryRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.security.ConfirmAuthorizationService;
import com.example.retail_loan_document_completeness_checker.security.LocalConfirmCaseScope;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(properties = "debug=false")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({
        DossierPersistenceService.class,
        DossierStaleService.class,
        NoOpDossierProcessStarter.class,
        ConfirmService.class,
        ConfirmEligibilityFactsProvider.class,
        ConfirmAuthorizationService.class,
        LocalConfirmCaseScope.class
})
class DossierStaleFlowTests {

    @Autowired
    DossierPersistenceService persistenceService;

    @Autowired
    DossierStaleService staleService;

    @Autowired
    ConfirmService confirmService;

    @Autowired
    ApplicationRepository applicationRepository;

    @Autowired
    DossierVersionRepository dossierVersionRepository;

    @Autowired
    AuditLogRepository auditLogRepository;

    @Autowired
    DecisionHistoryRepository decisionHistoryRepository;

    @Autowired
    EntityManager entityManager;

    private static final Authentication OFFICER_AUTH =
            new TestingAuthenticationToken("officer", "officer123", "ROLE_OFFICER");

    @Test
    void app2026007_reuploadLaborContractAfterReady_marksStalePreservesImmutableHistoryAndLocksConfirm() {
        // 09:00 — Upload v1 & chốt APP-2026-007 đạt chuẩn READY_FOR_CREDIT_REVIEW
        var v1 = persistenceService.saveUpload(
                new UploadDossierRequest("APP-2026-007", "UNSECURED_SALARIED_LOAN", "Nguyễn Văn A"),
                List.of(storedFile("F-007-V1-LC", "2_HopDongLaoDong_NguyenVanA.pdf"))
        );
        assertThat(v1.version()).isEqualTo(1);

        Application app = applicationRepository.findById("APP-2026-007").orElseThrow();
        app.setCompletenessStatus(CompletenessStatus.READY_FOR_CREDIT_REVIEW);
        applicationRepository.saveAndFlush(app);

        DecisionHistory morningDecision = new DecisionHistory();
        morningDecision.setDecisionId("DEC-0900-READY");
        morningDecision.setApplication(app);
        morningDecision.setLenderId(DossierStaleService.DEFAULT_LENDER_ID);
        morningDecision.setDossierVersion(1);
        morningDecision.setDecisionType(DecisionType.SNAPSHOT_VERIFIED);
        morningDecision.setDecisionStatus(CompletenessStatus.READY_FOR_CREDIT_REVIEW);
        morningDecision.setDecidedBy("officer");
        morningDecision.setReviewerName("Đặng Khánh Hợp");
        morningDecision.setNote("Chốt hồ sơ APP-2026-007 đạt chuẩn lúc 09:00 sáng.");
        morningDecision.setDecidedAt(Instant.parse("2026-12-15T02:00:00Z"));
        decisionHistoryRepository.saveAndFlush(morningDecision);

        // 10:30 — Khách hàng nộp thay thế bản Hợp đồng lao động mới (v2)
        var v2 = persistenceService.saveUpload(
                new UploadDossierRequest("APP-2026-007", "UNSECURED_SALARIED_LOAN", "Nguyễn Văn A"),
                List.of(storedFile("F-007-V2-LC", "2_HopDongLaoDong_Moi_NguyenVanA.pdf"))
        );

        assertThat(v2.version()).isEqualTo(2);
        assertThat(v2.completenessStatus()).isEqualTo(CompletenessStatus.STALE);
        assertThat(v2.staleReasonCode()).isEqualTo(StaleReasonCode.FILE_ADDED_OR_REPLACED);
        assertThat(v2.affectedDocumentTypes()).containsExactly("LABOR_CONTRACT");
        assertThat(v2.reopenRequiredConfirmation()).isTrue();
        assertThat(v2.staleAt()).isNotNull();

        // Lịch sử quyết định 09:00 vẫn nguyên vẹn, bất biến (read-only) + có thêm bản ghi STALE
        List<DecisionHistoryItem> history = staleService.getDecisionHistory("APP-2026-007");
        assertThat(history).hasSize(2);
        assertThat(history.get(0).decisionType()).isEqualTo(DecisionType.MARKED_STALE);
        assertThat(history.get(0).decisionStatus()).isEqualTo(CompletenessStatus.STALE);
        assertThat(history.get(0).previousDecisionId()).isEqualTo("DEC-0900-READY");
        assertThat(history.get(0).readOnly()).isTrue();
        assertThat(history.get(1).decisionId()).isEqualTo("DEC-0900-READY");
        assertThat(history.get(1).lenderId()).isEqualTo(DossierStaleService.DEFAULT_LENDER_ID);
        assertThat(history.get(1).decisionType()).isEqualTo(DecisionType.SNAPSHOT_VERIFIED);
        assertThat(history.get(1).decisionStatus()).isEqualTo(CompletenessStatus.READY_FOR_CREDIT_REVIEW);
        assertThat(history.get(1).note()).contains("09:00");
        assertThat(history.get(1).readOnly()).isTrue();

        // Lọc đúng lenderId trả đủ bản ghi; khác lenderId bị chặn 403
        assertThat(staleService.getDecisionHistory("APP-2026-007", DossierStaleService.DEFAULT_LENDER_ID))
                .extracting(DecisionHistoryItem::decisionId)
                .hasSize(2)
                .contains("DEC-0900-READY");
        assertThatThrownBy(() -> staleService.getDecisionHistory("APP-2026-007", "LENDER_HCM_01"))
                .isInstanceOf(DossierFileAccessException.class)
                .hasMessageContaining("Cross-lender");

        // Nút/luồng xác nhận bàn giao bị khóa khi đang STALE
        assertThatThrownBy(() -> confirmService.confirm(
                "APP-2026-007",
                new ConfirmDossierRequest("Đặng Khánh Hợp", "Thử chốt lại khi chưa mở lại rà soát", 2L),
                OFFICER_AUTH
        ))
                .isInstanceOf(ConfirmException.class)
                .extracting(ex -> ((ConfirmException) ex).code())
                .isEqualTo("DOSSIER_STALE_RECONFIRM_REQUIRED");

        // Bắt buộc xác nhận phần bị ảnh hưởng khi mở lại rà soát
        assertThatThrownBy(() -> staleService.reopenReview(
                "APP-2026-007",
                new ReopenReviewRequest(false, "Đặng Khánh Hợp", "Chưa kiểm tra", List.of("LABOR_CONTRACT")),
                OFFICER_AUTH
        ))
                .isInstanceOf(ConfirmException.class)
                .extracting(ex -> ((ConfirmException) ex).code())
                .isEqualTo("AFFECTED_SECTION_CONFIRMATION_REQUIRED");

        // Cán bộ xác nhận đã kiểm tra Hợp đồng lao động mới -> mở lại rà soát (REVIEW_NEEDED)
        StaleStatusResponse reopened = staleService.reopenReview(
                "APP-2026-007",
                new ReopenReviewRequest(true, "Đặng Khánh Hợp", "Đã rà soát lại Hợp đồng lao động mới", List.of("LABOR_CONTRACT")),
                OFFICER_AUTH
        );
        assertThat(reopened.previousStatus()).isEqualTo(CompletenessStatus.STALE);
        assertThat(reopened.currentStatus()).isEqualTo(CompletenessStatus.REVIEW_NEEDED);
        assertThat(reopened.handoffExportLocked()).isFalse();
        assertThat(reopened.reopenRequiredConfirmation()).isFalse();
        assertThat(reopened.decisionHistory()).hasSize(3);
        assertThat(reopened.decisionHistory().get(0).decisionType()).isEqualTo(DecisionType.REOPENED);
        assertThat(auditLogRepository.countByApplicationApplicationIdAndAction(
                "APP-2026-007", DossierStaleService.ACTION_DOSSIER_MARKED_STALE)).isEqualTo(1);
        assertThat(auditLogRepository.countByApplicationApplicationIdAndAction(
                "APP-2026-007", DossierStaleService.ACTION_REVIEW_REOPENED)).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(StaleReasonCode.class)
    void allFiveStaleReasonsInvalidateReadyDossierAndPreserveHistory(StaleReasonCode reasonCode) {
        String appId = "APP-STALE-" + reasonCode.ordinal();
        persistenceService.saveUpload(
                new UploadDossierRequest(appId, "UNSECURED_SALARIED_LOAN", "Khách Hàng Test"),
                List.of(storedFile("F-" + reasonCode.ordinal(), "1_CCCD.pdf"))
        );
        Application app = applicationRepository.findById(appId).orElseThrow();
        app.setCompletenessStatus(CompletenessStatus.READY_FOR_CREDIT_REVIEW);
        applicationRepository.saveAndFlush(app);

        StaleStatusResponse response = staleService.markStale(
                appId,
                new MarkStaleRequest(reasonCode, "Kích hoạt nguyên nhân " + reasonCode.name(), List.of("LABOR_CONTRACT"), "officer"),
                OFFICER_AUTH
        );

        assertThat(response.previousStatus()).isEqualTo(CompletenessStatus.READY_FOR_CREDIT_REVIEW);
        assertThat(response.currentStatus()).isEqualTo(CompletenessStatus.STALE);
        assertThat(response.staleReasonCode()).isEqualTo(reasonCode);
        assertThat(response.handoffExportLocked()).isTrue();
        assertThat(response.reopenRequiredConfirmation()).isTrue();
        assertThat(response.decisionHistory())
                .extracting(DecisionHistoryItem::decisionStatus)
                .containsExactly(CompletenessStatus.STALE, CompletenessStatus.READY_FOR_CREDIT_REVIEW);
    }

    @Test
    void decisionHistoryForbidsDelete() {
        persistenceService.saveUpload(
                new UploadDossierRequest("APP-IMMUTABLE", "UNSECURED_SALARIED_LOAN", "Nguyễn Văn B"),
                List.of(storedFile("F-IMM", "1_CCCD.pdf"))
        );
        Application app = applicationRepository.findById("APP-IMMUTABLE").orElseThrow();

        DecisionHistory record = new DecisionHistory();
        record.setDecisionId(UUID.randomUUID().toString());
        record.setApplication(app);
        record.setDossierVersion(1);
        record.setDecisionStatus(CompletenessStatus.READY_FOR_CREDIT_REVIEW);
        record.setDecidedBy("officer");
        record.setReviewerName("Đặng Khánh Hợp");
        record.setNote("Quyết định đã ký — cấm xóa");
        record.setDecidedAt(Instant.now());
        DecisionHistory managed = decisionHistoryRepository.saveAndFlush(record);

        assertThatThrownBy(() -> {
            entityManager.remove(managed);
            entityManager.flush();
        }).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void dmnFileIsCamunda85CompatibleAndHasTopPriorityStaleRuleForAllFiveReasons() throws Exception {
        try (InputStream stream = getClass().getClassLoader().getResourceAsStream("workflow/retail_loan_completeness.dmn")) {
            assertThat(stream).as("workflow/retail_loan_completeness.dmn on classpath").isNotNull();
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            Document doc = factory.newDocumentBuilder().parse(stream);

            Element definitions = doc.getDocumentElement();
            assertThat(definitions.getAttributeNS("http://camunda.org/schema/modeler/1.0", "executionPlatformVersion"))
                    .isEqualTo("8.5.0");

            NodeList inputs = doc.getElementsByTagNameNS("https://www.omg.org/spec/DMN/20191111/MODEL/", "input");
            assertThat(inputs.getLength()).isEqualTo(5);

            NodeList outputs = doc.getElementsByTagNameNS("https://www.omg.org/spec/DMN/20191111/MODEL/", "output");
            assertThat(outputs.getLength()).isEqualTo(1);
            assertThat(((Element) outputs.item(0)).getAttribute("name")).isEqualTo("completenessDecision");

            NodeList rules = doc.getElementsByTagNameNS("https://www.omg.org/spec/DMN/20191111/MODEL/", "rule");
            assertThat(rules.getLength()).isEqualTo(11);

            Element firstRule = (Element) rules.item(0);
            assertThat(firstRule.getAttribute("id")).isEqualTo("DecisionRule_Stale");
            NodeList firstRuleInputs = firstRule.getElementsByTagNameNS("https://www.omg.org/spec/DMN/20191111/MODEL/", "inputEntry");
            assertThat(firstRuleInputs.getLength()).isEqualTo(5);
            String staleInputExpr = firstRuleInputs.item(4).getTextContent().trim();
            for (StaleReasonCode reason : StaleReasonCode.values()) {
                assertThat(staleInputExpr).contains("\"" + reason.name() + "\"");
            }
            NodeList firstRuleOutputs = firstRule.getElementsByTagNameNS("https://www.omg.org/spec/DMN/20191111/MODEL/", "outputEntry");
            assertThat(firstRuleOutputs.item(0).getTextContent().trim()).isEqualTo("\"STALE\"");

            // Mọi rule trong decisionTable phải có đủ 5 inputEntry khớp với 5 cột input
            for (int i = 0; i < rules.getLength(); i++) {
                Element rule = (Element) rules.item(i);
                NodeList entries = rule.getElementsByTagNameNS("https://www.omg.org/spec/DMN/20191111/MODEL/", "inputEntry");
                assertThat(entries.getLength())
                        .as("Rule %s must have 5 inputEntry elements", rule.getAttribute("id"))
                        .isEqualTo(5);
            }
        }
    }

    @Test
    void triggerFileAddedOrReplacedAndSixDecisionTypesAlignWithTeamConventions() {
        assertThat(DecisionType.values()).containsExactly(
                DecisionType.SNAPSHOT_VERIFIED,
                DecisionType.EXCEPTION_REQUESTED,
                DecisionType.EXCEPTION_APPROVED,
                DecisionType.EXCEPTION_REJECTED,
                DecisionType.MARKED_STALE,
                DecisionType.REOPENED
        );
        assertThat(DossierStaleService.CAMUNDA_STALE_REOPEN_MESSAGE).isEqualTo("MSG_DOSSIER_STALE_REOPEN");
        assertThat(DossierStaleService.DMN_OUTPUT_VARIABLE).isEqualTo("completenessDecision");

        persistenceService.saveUpload(
                new UploadDossierRequest("APP-TRIGGER-01", "UNSECURED_SALARIED_LOAN", "Nguyễn Văn C"),
                List.of(storedFile("F-TRG-1", "2_HopDongLaoDong.pdf"))
        );
        Application app = applicationRepository.findById("APP-TRIGGER-01").orElseThrow();
        app.setCompletenessStatus(CompletenessStatus.READY_FOR_CREDIT_REVIEW);
        applicationRepository.saveAndFlush(app);

        assertThatThrownBy(() -> staleService.triggerFileAddedOrReplaced(
                "APP-TRIGGER-01",
                List.of("LABOR_CONTRACT"),
                "Khách hàng thay thế Hợp đồng lao động qua luồng upload tách biệt",
                "LENDER_HN_02",
                OFFICER_AUTH
        )).isInstanceOf(DossierFileAccessException.class)
                .hasMessageContaining("Cross-lender");

        var triggered = staleService.triggerFileAddedOrReplaced(
                "APP-TRIGGER-01",
                List.of("LABOR_CONTRACT"),
                "Khách hàng thay thế Hợp đồng lao động qua luồng upload tách biệt",
                DossierStaleService.DEFAULT_LENDER_ID,
                OFFICER_AUTH
        );

        assertThat(triggered).isPresent();
        assertThat(triggered.get().currentStatus()).isEqualTo(CompletenessStatus.STALE);
        assertThat(triggered.get().staleReasonCode()).isEqualTo(StaleReasonCode.FILE_ADDED_OR_REPLACED);
        assertThat(triggered.get().decisionHistory().get(0).lenderId()).isEqualTo(DossierStaleService.DEFAULT_LENDER_ID);
        assertThat(triggered.get().decisionHistory().get(0).decisionType()).isEqualTo(DecisionType.MARKED_STALE);
    }

    @ParameterizedTest
    @CsvSource({
            "P1, P2, false, false, POLICY_VERSION_CHANGED",
            "P1, P2, true,  false, POLICY_VERSION_CHANGED",
            "P1, P1, false, true,  CONTEXT_CHANGED",
            "P1, P1, true,  false, FILE_ADDED_OR_REPLACED",
            "P1, P1, false, false, MANIFEST_CHANGED",
            ",   P2, false, false, MANIFEST_CHANGED"
    })
    void importAfterReadyBindsReasonToVersionHistoryAndAudit(
            String oldPolicy, String newPolicy, boolean replace, boolean changeName, StaleReasonCode expected) {
        String id = "APP-POLICY";
        String product = "UNSECURED_SALARIED_LOAN";
        persistenceService.saveUpload(new UploadDossierRequest(id, product, "A"),
                List.of(storedFile("FIRST", "1_CCCD.pdf"), statement("SECOND", "b")), null, oldPolicy);
        Application app = applicationRepository.findById(id).orElseThrow();
        app.setCompletenessStatus(CompletenessStatus.READY_FOR_CREDIT_REVIEW);
        applicationRepository.saveAndFlush(app);
        entityManager.clear();

        // Reverse multipart order. Replacing B by another A must still change the inventory.
        var result = persistenceService.saveUpload(new UploadDossierRequest(id, product, changeName ? "B" : "A"),
                List.of(statement("THIRD", replace ? "a" : "b"), storedFile("FOURTH", "1_CCCD.pdf")), null, newPolicy);
        entityManager.flush();
        entityManager.clear();
        assertThat(result.completenessStatus()).isEqualTo(CompletenessStatus.STALE);
        assertThat(result.staleReasonCode()).isEqualTo(expected);
        assertThat(result.reopenRequiredConfirmation()).isTrue();
        if (expected == StaleReasonCode.POLICY_VERSION_CHANGED) {
            assertThat(result.affectedDocumentTypes()).isEmpty();
        }
        var first = dossierVersionRepository.findByApplicationApplicationIdAndVersionNumber(id, 1).orElseThrow();
        var second = dossierVersionRepository.findByApplicationApplicationIdAndVersionNumber(id, 2).orElseThrow();
        assertThat(first.getManifestPolicyVersionHash()).isEqualTo(
                oldPolicy == null ? null : DossierSnapshotService.sha256(oldPolicy));
        assertThat(second.getManifestPolicyVersionHash()).isEqualTo(DossierSnapshotService.sha256(newPolicy));
        assertThat(second.getEvidencePolicy()).isNull();
        assertThat(staleService.getDecisionHistory(id).get(0).staleReasonCode()).isEqualTo(expected);
        assertThat(auditLogRepository.findByApplicationApplicationIdOrderByCreatedAtAsc(id))
                .filteredOn(a -> "DOSSIER_MARKED_STALE".equals(a.getAction()))
                .singleElement().satisfies(a -> assertThat(a.getDetails()).contains("staleReasonCode=" + expected));
    }

    private StoredFile statement(String id, String digestDigit) {
        return new StoredFile(id, "3_SaoKe.pdf", id + ".pdf", Path.of("uploads", id + ".pdf"),
                "application/pdf", 1024, digestDigit.repeat(64));
    }

    private StoredFile storedFile(String id, String originalFileName) {
        return new StoredFile(
                id,
                originalFileName,
                id + ".pdf",
                Path.of("uploads", id + ".pdf"),
                "application/pdf",
                1024,
                "a".repeat(64)
        );
    }
}

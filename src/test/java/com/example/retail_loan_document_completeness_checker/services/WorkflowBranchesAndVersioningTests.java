package com.example.retail_loan_document_completeness_checker.services;

import io.camunda.zeebe.client.ZeebeClient;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WorkflowBranchesAndVersioningTests {

    @Test
    void workflowFilesAreSingleSourceOfTruthAndValidXml() throws Exception {
        assertThat(Files.exists(Path.of("workflows"))).isFalse();

        String bpmnXml = Files.readString(Path.of("workflow/retail_loan_process.bpmn"), StandardCharsets.UTF_8);
        String dmnXml = Files.readString(Path.of("workflow/retail_loan_completeness.dmn"), StandardCharsets.UTF_8);

        Document bpmnDoc = parseXml(bpmnXml);
        Document dmnDoc = parseXml(dmnXml);

        assertThat(bpmnDoc.getDocumentElement().getTagName()).isEqualTo("bpmn:definitions");
        assertThat(dmnDoc.getDocumentElement().getTagName()).isEqualTo("definitions");
        assertThat(bpmnXml).contains("id=\"retail-loan-document-completeness\"");

        var calledDecisions = bpmnDoc.getElementsByTagNameNS("http://camunda.org/schema/zeebe/1.0", "calledDecision");
        var decisions = dmnDoc.getElementsByTagNameNS(dmnDoc.getDocumentElement().getNamespaceURI(), "decision");
        assertThat(calledDecisions.getLength()).isEqualTo(1);
        assertThat(decisions.getLength()).isEqualTo(1);
        assertThat(((Element) calledDecisions.item(0)).getAttribute("decisionId"))
                .isEqualTo(((Element) decisions.item(0)).getAttribute("id"));
    }

    @Test
    void bpmnContainsAllSprint4BranchesAndSyncedConventions() throws Exception {
        String bpmnXml = Files.readString(Path.of("workflow/retail_loan_process.bpmn"), StandardCharsets.UTF_8);

        // 1. Bỏ rẽ tắt tự động duyệt sau DMN & đồng bộ biến output completenessDecision
        assertThat(bpmnXml).doesNotContain("Gateway_1d3m1te");
        assertThat(bpmnXml).contains("type=\"ocr-check\"");
        assertThat(bpmnXml).contains("resultVariable=\"completenessDecision\"");

        // 2. Đầy đủ các nhánh quyết định của cán bộ & duyệt ngoại lệ 2 cấp (CAT-01)
        assertThat(bpmnXml).contains("reviewAction = \"REJECTED\"");
        assertThat(bpmnXml).contains("reviewAction = \"REQUEST_MORE_EVIDENCE\"");
        assertThat(bpmnXml).contains("msg_supplement_uploaded");
        assertThat(bpmnXml).contains("reviewAction = \"ESCALATED\"");
        assertThat(bpmnXml).contains("exceptionAction = \"EXCEPTION_APPROVED\"");

        // 3. Đầy đủ Timer quá hạn (EXPIRED) & Message mở lại rà soát chuẩn nhóm (MSG_DOSSIER_STALE_REOPEN)
        assertThat(bpmnXml).contains("reviewSlaDuration");
        assertThat(bpmnXml).contains("supplementSlaDuration");
        assertThat(bpmnXml).contains("exceptionSlaDuration");
        assertThat(bpmnXml).contains("MSG_DOSSIER_STALE_REOPEN");
        assertThat(bpmnXml).contains("MsgDef_StaffStale");
        assertThat(bpmnXml).contains("MsgDef_SupplementStale");
        assertThat(bpmnXml).contains("MsgDef_ExceptionStale");
        assertThat(bpmnXml).contains("cycleNumber");
    }

    @Test
    void zeebeReopensStaffReviewAndPinsInstancesAcrossVersionUpgrade() throws Exception {
        Assumptions.assumeTrue(
                "true".equalsIgnoreCase(System.getenv("ZEEBE_LIVE_TEST")),
                "Set ZEEBE_LIVE_TEST=true with Docker Zeebe running to execute CAT-01 & CAT-04 live runtime tests"
        );

        String gatewayAddress = System.getenv().getOrDefault("CAMUNDA_GRPC_ADDRESS", "127.0.0.1:27500")
                .replace("http://", "");

        try (ZeebeClient client = ZeebeClient.newClientBuilder()
                .gatewayAddress(gatewayAddress)
                .usePlaintext()
                .build()) {

            // 1. Deploy bản chuẩn hiện tại (Version V)
            var deployV1 = client.newDeployResourceCommand()
                    .addResourceFile("workflow/retail_loan_completeness.dmn")
                    .addResourceFile("workflow/retail_loan_process.bpmn")
                    .send()
                    .join();
            int versionV = deployV1.getProcesses().get(0).getVersion();

            // 2. Tạo 1 hồ sơ đang chạy dở (in-flight) ở Version V trước khi nâng cấp
            var inFlightInstance = client.newCreateInstanceCommand()
                    .bpmnProcessId("retail-loan-document-completeness")
                    .latestVersion()
                    .variables(Map.of(
                            "applicationId", "APP-CAT04-INFLIGHT",
                            "dossierVersion", 1,
                            "currentCycleId", "CYCLE-1",
                            "cycleNumber", 1
                    ))
                    .send()
                    .join();
            assertThat(inFlightInstance.getVersion()).isEqualTo(versionV);

            var firstOcrJobs = client.newActivateJobsCommand().jobType("ocr-check")
                    .maxJobsToActivate(1).timeout(Duration.ofSeconds(30))
                    .requestTimeout(Duration.ofSeconds(10)).send().join().getJobs();
            assertThat(firstOcrJobs).singleElement().satisfies(job ->
                    assertThat(job.getProcessInstanceKey()).isEqualTo(inFlightInstance.getProcessInstanceKey()));
            client.newCompleteCommand(firstOcrJobs.get(0).getKey())
                    .variables(Map.of(
                            "nationalIdStatus", "VALID",
                            "laborContractStatus", "VALID",
                            "bankStatementStatus", "VALID",
                            "loanApplicationStatus", "VALID"
                    ))
                    .send().join();

            // A READY decision must reach staff review, where STALE can open a new OCR cycle.
            client.newPublishMessageCommand().messageName("MSG_DOSSIER_STALE_REOPEN")
                    .correlationKey("APP-CAT04-INFLIGHT").timeToLive(Duration.ofSeconds(30))
                    .send().join();
            var reopenedOcrJobs = client.newActivateJobsCommand().jobType("ocr-check")
                    .maxJobsToActivate(1).timeout(Duration.ofSeconds(30))
                    .requestTimeout(Duration.ofSeconds(10)).send().join().getJobs();
            assertThat(reopenedOcrJobs).singleElement().satisfies(job -> {
                assertThat(job.getProcessInstanceKey()).isEqualTo(inFlightInstance.getProcessInstanceKey());
                assertThat(job.getVariablesAsMap()).containsEntry("cycleNumber", 2);
            });

            // 3. Nâng cấp phiên bản mới (Version V + 1) để kiểm chứng CAT-04 (Version Pinning)
            String upgradedBpmn = Files.readString(Path.of("workflow/retail_loan_process.bpmn"), StandardCharsets.UTF_8)
                    .replace("Retail Loan Document Completeness Process", "Retail Loan Document Completeness Process (vNext)");
            var deployV2 = client.newDeployResourceCommand()
                    .addResourceBytes(upgradedBpmn.getBytes(StandardCharsets.UTF_8), "retail_loan_process.bpmn")
                    .send()
                    .join();
            int versionVNext = deployV2.getProcesses().get(0).getVersion();
            assertThat(versionVNext).isGreaterThan(versionV);

            // 4. Tạo instance mới sau khi nâng cấp -> chạy trên Version V + 1, trong khi instance cũ vẫn pin ở Version V
            var newVersionInstance = client.newCreateInstanceCommand()
                    .bpmnProcessId("retail-loan-document-completeness")
                    .latestVersion()
                    .variables(Map.of(
                            "applicationId", "APP-CAT04-NEW-VER",
                            "dossierVersion", 1,
                            "reviewSlaDuration", "PT2S"
                    ))
                    .send()
                    .join();
            assertThat(newVersionInstance.getVersion()).isEqualTo(versionVNext);

            // Dọn dẹp 2 instance test
            client.newCancelInstanceCommand(inFlightInstance.getProcessInstanceKey())
                    .requestTimeout(Duration.ofSeconds(5)).send().join();
            client.newCancelInstanceCommand(newVersionInstance.getProcessInstanceKey())
                    .requestTimeout(Duration.ofSeconds(5)).send().join();
        }
    }

    private Document parseXml(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        try (InputStream is = new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))) {
            return factory.newDocumentBuilder().parse(is);
        }
    }
}

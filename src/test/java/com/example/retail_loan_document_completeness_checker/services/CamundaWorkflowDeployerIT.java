package com.example.retail_loan_document_completeness_checker.services;

import io.camunda.zeebe.client.ZeebeClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "app.camunda.enabled=true",
        "app.camunda.deploy-workflow=true",
        "zeebe.client.worker.override.ocr-check.enabled=false",
        "camunda.client.zeebe.gateway-url=${CAMUNDA_IT_GRPC_ADDRESS:http://127.0.0.1:27500}",
        "camunda.client.zeebe.base-url=${CAMUNDA_IT_REST_ADDRESS:http://127.0.0.1:18088}",
        "camunda.client.operate.base-url=${CAMUNDA_IT_OPERATE_ADDRESS:http://127.0.0.1:18091}",
        "camunda.client.tasklist.base-url=${CAMUNDA_IT_TASKLIST_ADDRESS:http://127.0.0.1:18092}",
        "spring.datasource.url=jdbc:h2:mem:camunda-workflow-deployer-it;MODE=MSSQLServer;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("test")
class CamundaWorkflowDeployerIT {

    @Autowired
    private ZeebeClient zeebeClient;

    @Autowired
    private CamundaWorkflowDeployer workflowDeployer;

    @Test
    void deploysPackagedLoanProcessAndDecisionToCamunda85() {
        assertThat(System.getenv("CAMUNDA_IT_ISOLATED"))
                .as("Set CAMUNDA_IT_ISOLATED=true only for the isolated Camunda 8.5 cluster")
                .isEqualTo("true");
        assertThat(workflowDeployer).isNotNull();

        var topology = zeebeClient.newTopologyRequest()
                .requestTimeout(Duration.ofSeconds(10))
                .send()
                .join();

        assertThat(topology.getGatewayVersion()).isEqualTo("8.5.0");

        var incomplete = zeebeClient.newEvaluateDecisionCommand()
                .decisionId("loan_completeness_decision")
                .variables(Map.of(
                        "nationalIdStatus", "MISSING_BACK_SIDE",
                        "laborContractStatus", "VALID",
                        "bankStatementStatus", "VALID",
                        "loanApplicationStatus", "VALID"
                ))
                .send()
                .join();
        assertThat(incomplete.getDecisionOutput()).contains("INCOMPLETE");

        var ready = zeebeClient.newEvaluateDecisionCommand()
                .decisionId("loan_completeness_decision")
                .variables(Map.of(
                        "nationalIdStatus", "VALID",
                        "laborContractStatus", "VALID",
                        "bankStatementStatus", "VALID",
                        "loanApplicationStatus", "VALID"
                ))
                .send()
                .join();
        assertThat(ready.getDecisionOutput()).contains("READY_FOR_CREDIT_REVIEW");
    }
}

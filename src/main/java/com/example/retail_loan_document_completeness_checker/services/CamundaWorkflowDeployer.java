package com.example.retail_loan_document_completeness_checker.services;

import io.camunda.zeebe.client.ZeebeClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
        name = {"app.camunda.enabled", "app.camunda.deploy-workflow"},
        havingValue = "true"
)
public class CamundaWorkflowDeployer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CamundaWorkflowDeployer.class);

    private final ZeebeClient zeebeClient;
    private final String processId;

    public CamundaWorkflowDeployer(
            ZeebeClient zeebeClient,
            @Value("${app.camunda.process-id:retail-loan-document-completeness}") String processId
    ) {
        this.zeebeClient = zeebeClient;
        this.processId = processId;
    }

    @Override
    public void run(ApplicationArguments args) {
        var deployment = zeebeClient.newDeployResourceCommand()
                .addResourceFromClasspath("workflow/retail_loan_process.bpmn")
                .addResourceFromClasspath("workflow/retail_loan_completeness.dmn")
                .send()
                .join();

        var process = deployment.getProcesses().stream()
                .filter(candidate -> processId.equals(candidate.getBpmnProcessId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "Camunda deployment did not include " + processId));

        log.info("Deployed Camunda process {} version {}",
                process.getBpmnProcessId(), process.getVersion());
    }
}

package com.example.retail_loan_document_completeness_checker.services;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("!test")
public class LocalConfirmWorkflowGateway implements ConfirmWorkflowGateway {

    private final boolean camundaEnabled;

    public LocalConfirmWorkflowGateway(@Value("${app.camunda.enabled:false}") boolean camundaEnabled) {
        this.camundaEnabled = camundaEnabled;
    }

    @Override
    public TaskState inspect(String applicationId, long dossierVersion) {
        if (camundaEnabled) {
            return TaskState.UNKNOWN;
        }
        return TaskState.VERIFIED_ABSENT;
    }
}
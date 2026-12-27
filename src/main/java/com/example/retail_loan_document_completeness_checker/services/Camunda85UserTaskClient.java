package com.example.retail_loan_document_completeness_checker.services;

import io.camunda.zeebe.client.ZeebeClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/** Camunda 8.5 native User Tasks. Empty search is never proof of absence. */
@Component
@ConditionalOnProperty(name = "app.camunda.enabled", havingValue = "true")
public final class Camunda85UserTaskClient {
    private static final Logger log = LoggerFactory.getLogger(Camunda85UserTaskClient.class);

    public enum LookupState { OPEN, ALREADY_COMPLETED, UNKNOWN, LOOKUP_FAILED, MULTIPLE_MATCHES, WRONG_CASE_OR_VERSION }
    public enum CompletionState { COMPLETED, ALREADY_COMPLETED, WRONG_TASK, UNKNOWN }

    public record Correlation(String applicationId, long dossierVersion, long processInstanceKey,
                              long processDefinitionKey, String processId, String elementId, String tenantId) {
        public Correlation {
            if (applicationId == null || applicationId.isBlank() || dossierVersion <= 0
                    || processInstanceKey <= 0 || processDefinitionKey <= 0
                    || processId == null || processId.isBlank()
                    || elementId == null || elementId.isBlank()
                    || tenantId == null || tenantId.isBlank()) {
                throw new IllegalArgumentException("Complete, positive Camunda correlation is required");
            }
        }
    }

    public record Lookup(LookupState state, Long taskKey) {
        public Lookup {
            Objects.requireNonNull(state);
            if ((state == LookupState.OPEN || state == LookupState.ALREADY_COMPLETED)
                    != (taskKey != null && taskKey > 0)) {
                throw new IllegalArgumentException("Only verified tasks can expose a key");
            }
        }
    }

    private final ZeebeClient client;
    private final Camunda85QueryClient queries;
    private final Duration timeout;

    @Autowired
    public Camunda85UserTaskClient(ZeebeClient client, Camunda85QueryClient queries) {
        this(client, queries, Duration.ofSeconds(5));
    }

    Camunda85UserTaskClient(ZeebeClient client, Camunda85QueryClient queries, Duration timeout) {
        this.client = Objects.requireNonNull(client);
        this.queries = Objects.requireNonNull(queries);
        this.timeout = Objects.requireNonNull(timeout);
    }

    public Lookup lookup(Correlation correlation) {
        try {
            var tasks = queries.tasks(correlation.processInstanceKey(), correlation.elementId());
            if (tasks == null || !tasks.isArray()) {
                log.warn("CAMUNDA_LOOKUP_INVALID appId={} v={} piKey={} elem={}",
                        correlation.applicationId(), correlation.dossierVersion(),
                        correlation.processInstanceKey(), correlation.elementId());
                return new Lookup(LookupState.LOOKUP_FAILED, null);
            }
            if (tasks.isEmpty()) {
                log.warn("CAMUNDA_LOOKUP_EMPTY appId={} v={} piKey={} elem={}",
                        correlation.applicationId(), correlation.dossierVersion(),
                        correlation.processInstanceKey(), correlation.elementId());
                return new Lookup(LookupState.UNKNOWN, null);
            }
            if (tasks.size() != 1) {
                log.warn("CAMUNDA_LOOKUP_MULTIPLE appId={} v={} piKey={} count={}",
                        correlation.applicationId(), correlation.dossierVersion(),
                        correlation.processInstanceKey(), tasks.size());
                return new Lookup(LookupState.MULTIPLE_MATCHES, null);
            }
            long key = tasks.get(0).path("id").asLong();
            return key <= 0 ? new Lookup(LookupState.LOOKUP_FAILED, null) : get(correlation, key);
        } catch (RuntimeException exception) {
            log.warn("CAMUNDA_LOOKUP_EXCEPTION appId={} piKey={} err={}",
                    correlation.applicationId(), correlation.processInstanceKey(), exception.getMessage());
            return new Lookup(LookupState.LOOKUP_FAILED, null);
        }
    }

    public Lookup get(Correlation correlation, long taskKey) {
        if (taskKey <= 0) throw new IllegalArgumentException("taskKey must be positive");
        try {
            var task = queries.task(taskKey);
            if (task == null) return new Lookup(LookupState.LOOKUP_FAILED, null);
            var process = queries.process(correlation.processInstanceKey());
            boolean varsMatch = matchesVariables(correlation);
            if (task.path("id").asLong() != taskKey
                    || task.path("processInstanceKey").asLong() != correlation.processInstanceKey()
                    || task.path("processDefinitionKey").asLong() != correlation.processDefinitionKey()
                    || !correlation.elementId().equals(task.path("taskDefinitionId").asString())
                    || !correlation.tenantId().equals(task.path("tenantId").asString())
                    || process.path("key").asLong() != correlation.processInstanceKey()
                    || process.path("processDefinitionKey").asLong() != correlation.processDefinitionKey()
                    || !correlation.processId().equals(process.path("bpmnProcessId").asString())
                    || !correlation.tenantId().equals(process.path("tenantId").asString())
                    || !varsMatch) {
                log.warn("CAMUNDA_TASK_MISMATCH appId={} v={} taskKey={} varsMatch={} taskState={} procDef={}",
                        correlation.applicationId(), correlation.dossierVersion(), taskKey, varsMatch,
                        task.path("taskState").asString(), process.path("processDefinitionKey").asLong());
                return new Lookup(LookupState.WRONG_CASE_OR_VERSION, null);
            }
            String state = task.path("taskState").asString();
            if ("CREATED".equals(state)) return new Lookup(LookupState.OPEN, taskKey);
            if ("COMPLETED".equals(state)) return new Lookup(LookupState.ALREADY_COMPLETED, taskKey);
            log.warn("CAMUNDA_TASK_UNKNOWN_STATE appId={} taskKey={} state={}",
                    correlation.applicationId(), taskKey, state);
            return new Lookup(LookupState.UNKNOWN, null);
        } catch (RuntimeException exception) {
            log.warn("CAMUNDA_GET_EXCEPTION appId={} taskKey={} err={}",
                    correlation.applicationId(), taskKey, exception.getMessage());
            return new Lookup(LookupState.LOOKUP_FAILED, null);
        }
    }

    public CompletionState complete(Correlation correlation, long taskKey, Map<String, Object> variables) {
        Objects.requireNonNull(variables);
        Lookup current = get(correlation, taskKey);
        if (current.state() == LookupState.ALREADY_COMPLETED) return CompletionState.ALREADY_COMPLETED;
        if (current.state() == LookupState.WRONG_CASE_OR_VERSION) return CompletionState.WRONG_TASK;
        if (current.state() != LookupState.OPEN) return CompletionState.UNKNOWN;
        try {
            client.newUserTaskCompleteCommand(taskKey).variables(Map.copyOf(variables))
                    .requestTimeout(timeout).send().join();
            return CompletionState.COMPLETED;
        } catch (RuntimeException exception) {
            log.warn("CAMUNDA_COMPLETE_FAILED appId={} taskKey={} err={}",
                    correlation.applicationId(), taskKey, exception.getMessage());
            return CompletionState.UNKNOWN;
        }
    }

    /** A completed task alone is insufficient: the operation marker must be visible on its process. */
    public boolean completedBy(Correlation correlation, long taskKey, String operationId) {
        Lookup current = get(correlation, taskKey);
        if (current.state() != LookupState.ALREADY_COMPLETED) {
            log.warn("CAMUNDA_COMPLETED_BY_STATE opId={} taskKey={} state={}",
                    operationId, taskKey, current.state());
            return false;
        }
        try {
            var marker = queries.rootVariable(correlation.processInstanceKey(), "confirmOperationId", correlation.tenantId());
            boolean matched = marker.isString() && operationId.equals(marker.asString());
            if (!matched) {
                log.warn("CAMUNDA_MARKER_MISMATCH opId={} piKey={} marker={}",
                        operationId, correlation.processInstanceKey(), marker);
            }
            return matched;
        } catch (RuntimeException exception) {
            log.warn("CAMUNDA_MARKER_QUERY_FAILED opId={} piKey={} err={}",
                    operationId, correlation.processInstanceKey(), exception.getMessage());
            return false;
        }
    }

    private boolean matchesVariables(Correlation correlation) {
        var id = queries.rootVariable(correlation.processInstanceKey(), "applicationId", correlation.tenantId());
        var version = queries.rootVariable(correlation.processInstanceKey(), "dossierVersion", correlation.tenantId());
        return id.isString() && correlation.applicationId().equals(id.asString())
                && version.isIntegralNumber() && version.canConvertToLong()
                && correlation.dossierVersion() == version.asLong();
    }
}
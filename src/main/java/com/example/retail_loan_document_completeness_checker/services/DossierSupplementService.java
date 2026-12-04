package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.RequestSupplementRequest;
import com.example.retail_loan_document_completeness_checker.dto.RequestSupplementResponse;
import com.example.retail_loan_document_completeness_checker.dto.SupplementRequestHistoryItem;
import com.example.retail_loan_document_completeness_checker.exceptions.SupplementRequestException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Service
public class DossierSupplementService {

    public static final String ACTION_SUPPLEMENT_REQUESTED = "SUPPLEMENT_REQUESTED";

    private final ApplicationRepository applicationRepository;
    private final AuditLogRepository auditLogRepository;

    public DossierSupplementService(ApplicationRepository applicationRepository,
                                    AuditLogRepository auditLogRepository) {
        this.applicationRepository = applicationRepository;
        this.auditLogRepository = auditLogRepository;
    }

    @Transactional
    public RequestSupplementResponse requestSupplement(String applicationId,
                                                       RequestSupplementRequest request,
                                                       Authentication authentication) {
        if (request == null || request.reason() == null || request.reason().trim().isEmpty()) {
            throw new SupplementRequestException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_SUPPLEMENT_REASON",
                    "Supplement reason must not be blank"
            );
        }

        Application application = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new SupplementRequestException(
                        HttpStatus.NOT_FOUND,
                        "DOSSIER_NOT_FOUND",
                        "Dossier not found with applicationId: " + applicationId
                ));

        CompletenessStatus previousStatus = application.getCompletenessStatus();
        if (previousStatus == CompletenessStatus.READY_FOR_CREDIT_REVIEW) {
            throw new SupplementRequestException(
                    HttpStatus.CONFLICT,
                    "DOSSIER_ALREADY_CONFIRMED",
                    "Cannot request supplement because dossier is already READY_FOR_CREDIT_REVIEW"
            );
        }

        String sanitizedReason = request.reason().trim().replace("|", "/");
        String actor = resolveActor(request.requestedBy(), authentication);
        List<String> missingDocs = request.missingDocuments() == null
                ? List.of()
                : request.missingDocuments().stream()
                .filter(doc -> doc != null && !doc.isBlank())
                .map(String::trim)
                .toList();

        Instant now = Instant.now();
        application.setCompletenessStatus(CompletenessStatus.INCOMPLETE);
        applicationRepository.save(application);

        String auditLogId = UUID.randomUUID().toString();
        AuditLog auditLog = new AuditLog();
        auditLog.setAuditLogId(auditLogId);
        auditLog.setApplication(application);
        auditLog.setAction(ACTION_SUPPLEMENT_REQUESTED);
        auditLog.setDetails(buildAuditDetails(sanitizedReason, actor, previousStatus, missingDocs, now));
        auditLog.setCreatedAt(now);
        auditLogRepository.save(auditLog);

        return new RequestSupplementResponse(
                application.getApplicationId(),
                previousStatus,
                CompletenessStatus.INCOMPLETE,
                sanitizedReason,
                missingDocs,
                actor,
                auditLogId,
                now,
                "Supplement request recorded and dossier status updated to INCOMPLETE"
        );
    }

    @Transactional(readOnly = true)
    public List<SupplementRequestHistoryItem> getSupplementHistory(String applicationId) {
        if (!applicationRepository.existsById(applicationId)) {
            throw new SupplementRequestException(
                    HttpStatus.NOT_FOUND,
                    "DOSSIER_NOT_FOUND",
                    "Dossier not found with applicationId: " + applicationId
            );
        }

        return auditLogRepository.findAll().stream()
                .filter(log -> ACTION_SUPPLEMENT_REQUESTED.equals(log.getAction()))
                .filter(log -> log.getApplication() != null
                        && applicationId.equals(log.getApplication().getApplicationId()))
                .sorted(Comparator.comparing(AuditLog::getCreatedAt).reversed())
                .map(log -> new SupplementRequestHistoryItem(
                        log.getAuditLogId(),
                        applicationId,
                        log.getAction(),
                        extractField(log.getDetails(), "reason="),
                        extractField(log.getDetails(), "requestedBy="),
                        log.getDetails(),
                        log.getCreatedAt()
                ))
                .toList();
    }

    private String resolveActor(String requestedBy, Authentication authentication) {
        if (requestedBy != null && !requestedBy.trim().isEmpty()) {
            return requestedBy.trim().replace("|", "/");
        }
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getName() != null && !authentication.getName().isBlank()) {
            return authentication.getName();
        }
        return "reviewer";
    }

    private String buildAuditDetails(String reason,
                                     String actor,
                                     CompletenessStatus previousStatus,
                                     List<String> missingDocs,
                                     Instant requestedAt) {
        String docsPart = missingDocs.isEmpty() ? "NONE" : String.join(",", missingDocs);
        String raw = "reason=" + reason
                + " | requestedBy=" + actor
                + " | previousStatus=" + (previousStatus != null ? previousStatus.name() : "UNKNOWN")
                + " | newStatus=" + CompletenessStatus.INCOMPLETE.name()
                + " | missingDocuments=" + docsPart
                + " | requestedAt=" + requestedAt;
        return raw.length() <= 1000 ? raw : raw.substring(0, 1000);
    }

    private String extractField(String details, String prefix) {
        if (details == null) {
            return "";
        }
        for (String part : details.split("\\s*\\|\\s*")) {
            if (part.startsWith(prefix)) {
                return part.substring(prefix.length());
            }
        }
        return "";
    }
}
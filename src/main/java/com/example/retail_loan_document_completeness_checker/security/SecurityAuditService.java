package com.example.retail_loan_document_completeness_checker.security;

import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Instant;
import java.util.UUID;

@Service
public class SecurityAuditService {

    public static final String REQUEST_LOGGED_ATTR = "SECURITY_AUDIT_LOGGED";

    private static final Logger log = LoggerFactory.getLogger(SecurityAuditService.class);
    private static final int AUDIT_DETAILS_MAX_LENGTH = 1000;

    private final ObjectProvider<ApplicationRepository> applicationRepositories;
    private final ObjectProvider<AuditLogRepository> auditLogRepositories;

    public SecurityAuditService(
            ObjectProvider<ApplicationRepository> applicationRepositories,
            ObjectProvider<AuditLogRepository> auditLogRepositories
    ) {
        this.applicationRepositories = applicationRepositories;
        this.auditLogRepositories = auditLogRepositories;
    }

    public boolean isAlreadyLoggedForCurrentRequest() {
        HttpServletRequest request = currentRequest();
        return request != null && Boolean.TRUE.equals(request.getAttribute(REQUEST_LOGGED_ATTR));
    }

    public void recordSecurityEvent(
            String action,
            String applicationId,
            Application knownApplication,
            Authentication actor,
            String reasonCode,
            String detail
    ) {
        String safeAction = (action == null || action.isBlank()) ? "SECURITY_ACCESS_DENIED" : action.trim();
        String safeActor = (actor != null && actor.getName() != null && !actor.getName().isBlank())
                ? PiiMaskingUtil.maskIdentifier(actor.getName())
                : "anonymous";
        String safeAppId = (applicationId == null || applicationId.isBlank())
                ? "N/A"
                : PiiMaskingUtil.maskText(applicationId.trim());
        String safeReason = (reasonCode == null || reasonCode.isBlank())
                ? safeAction
                : PiiMaskingUtil.maskText(reasonCode.trim());
        String safeDetail = (detail == null || detail.isBlank())
                ? ""
                : PiiMaskingUtil.maskText(detail.trim());

        String payload = "reason=" + safeReason
                + ";applicationId=" + safeAppId
                + ";actor=" + safeActor
                + (safeDetail.isEmpty() ? "" : ";detail=" + safeDetail);
        payload = truncate(payload, AUDIT_DETAILS_MAX_LENGTH);

        log.warn("SECURITY_AUDIT {} {}", safeAction, payload);
        markCurrentRequestLogged();

        AuditLogRepository auditRepo = auditLogRepositories != null ? auditLogRepositories.getIfAvailable() : null;
        if (auditRepo == null) {
            return;
        }

        Application target = knownApplication;
        if (target == null && applicationId != null && !applicationId.isBlank() && applicationRepositories != null) {
            ApplicationRepository appRepo = applicationRepositories.getIfAvailable();
            if (appRepo != null) {
                target = appRepo.findById(applicationId).orElse(null);
            }
        }
        if (target == null) {
            return;
        }

        try {
            AuditLog audit = new AuditLog();
            audit.setAuditLogId(UUID.randomUUID().toString());
            audit.setAction(safeAction);
            audit.setDetails(payload);
            audit.setCreatedAt(Instant.now());
            audit.setApplication(target);
            auditRepo.save(audit);
        } catch (RuntimeException ex) {
            log.warn("Could not persist {} audit log for {}", safeAction, safeAppId);
        }
    }

    private void markCurrentRequestLogged() {
        HttpServletRequest request = currentRequest();
        if (request != null) {
            request.setAttribute(REQUEST_LOGGED_ATTR, Boolean.TRUE);
        }
    }

    private static HttpServletRequest currentRequest() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servletAttrs) {
            return servletAttrs.getRequest();
        }
        return null;
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
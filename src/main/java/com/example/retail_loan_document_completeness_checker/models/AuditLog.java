package com.example.retail_loan_document_completeness_checker.models;

import com.example.retail_loan_document_completeness_checker.security.PiiMaskingUtil;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.Nationalized;

import java.time.Instant;

@Entity
@Table(name = "AuditLogs")
public class AuditLog {

    @Id
    @Column(name = "audit_log_id", length = 50)
    private String auditLogId;

    @Column(name = "action", nullable = false, length = 100)
    private String action;

    @Column(name = "details", length = 1000)
    @Nationalized
    private String details;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "application_id", nullable = false)
    private Application application;

    @Column(name = "retention_class", length = 50)
    private String retentionClass;

    @Column(name = "deletion_or_hold_state", length = 24)
    private String deletionOrHoldState;

    @Column(name = "export_id", length = 50)
    private String exportId;

    public String getRetentionClass() { return retentionClass; }
    public String getDeletionOrHoldState() { return deletionOrHoldState; }
    public String getExportId() { return exportId; }
    public void setExportId(String exportId) { this.exportId = exportId; }

    public void captureRetention(DossierVersion version) {
        retentionClass = version.getRetentionClass();
        deletionOrHoldState = version.getDeletionOrHoldState();
    }

    public AuditLog() {}

    public String getAuditLogId() { return auditLogId; }
    public void setAuditLogId(String auditLogId) { this.auditLogId = auditLogId; }

    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }

    public String getDetails() { return details; }
    public void setDetails(String details) {
        String masked = PiiMaskingUtil.maskText(details);
        this.details = masked != null && masked.length() > 1000 ? masked.substring(0, 1000) : masked;
    }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Application getApplication() { return application; }
    public void setApplication(Application application) { this.application = application; }
}

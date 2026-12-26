package com.example.retail_loan_document_completeness_checker.models;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PreRemove;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.Nationalized;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * Bảng lịch sử quyết định bất biến (chỉ đọc / append-only).
 * Cấm mọi thao tác UPDATE hoặc DELETE trên bản ghi quyết định đã ký.
 */
@Entity
@Immutable
@Table(name = "DecisionHistory")
public class DecisionHistory {

    @Id
    @Column(name = "decision_id", length = 50, updatable = false, nullable = false)
    private String decisionId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "application_id", nullable = false, updatable = false)
    private Application application;

    @Column(name = "lender_id", length = 100, updatable = false)
    private String lenderId;

    @Column(name = "dossier_version", nullable = false, updatable = false)
    private int dossierVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision_type", length = 40, updatable = false)
    private DecisionType decisionType;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision_status", nullable = false, length = 40, updatable = false)
    private CompletenessStatus decisionStatus;

    @Column(name = "decided_by", nullable = false, length = 200, updatable = false)
    private String decidedBy;

    @Nationalized
    @Column(name = "reviewer_name", length = 200, updatable = false)
    private String reviewerName;

    @Enumerated(EnumType.STRING)
    @Column(name = "stale_reason_code", length = 50, updatable = false)
    private StaleReasonCode staleReasonCode;

    @Column(name = "affected_document_types", length = 300, updatable = false)
    private String affectedDocumentTypes;

    @Nationalized
    @Column(name = "note", length = 1000, updatable = false)
    private String note;

    @Column(name = "previous_decision_id", length = 50, updatable = false)
    private String previousDecisionId;

    @JdbcTypeCode(SqlTypes.TIMESTAMP)
    @Column(name = "decided_at", nullable = false, updatable = false)
    private Instant decidedAt;

    public DecisionHistory() {}

    @PreUpdate
    void preventUpdate() {
        throw new UnsupportedOperationException(
                "DecisionHistory is immutable and read-only; modifying signed decisions is forbidden");
    }

    @PreRemove
    void preventDelete() {
        throw new UnsupportedOperationException(
                "DecisionHistory is immutable and read-only; deleting signed decisions is forbidden");
    }

    public String getDecisionId() { return decisionId; }
    public void setDecisionId(String decisionId) { this.decisionId = decisionId; }

    public Application getApplication() { return application; }
    public void setApplication(Application application) { this.application = application; }

    public String getLenderId() { return lenderId; }
    public void setLenderId(String lenderId) { this.lenderId = lenderId; }

    public int getDossierVersion() { return dossierVersion; }
    public void setDossierVersion(int dossierVersion) { this.dossierVersion = dossierVersion; }

    public DecisionType getDecisionType() { return decisionType; }
    public void setDecisionType(DecisionType decisionType) { this.decisionType = decisionType; }

    public CompletenessStatus getDecisionStatus() { return decisionStatus; }
    public void setDecisionStatus(CompletenessStatus decisionStatus) { this.decisionStatus = decisionStatus; }

    public String getDecidedBy() { return decidedBy; }
    public void setDecidedBy(String decidedBy) { this.decidedBy = decidedBy; }

    public String getReviewerName() { return reviewerName; }
    public void setReviewerName(String reviewerName) { this.reviewerName = reviewerName; }

    public StaleReasonCode getStaleReasonCode() { return staleReasonCode; }
    public void setStaleReasonCode(StaleReasonCode staleReasonCode) { this.staleReasonCode = staleReasonCode; }

    public String getAffectedDocumentTypes() { return affectedDocumentTypes; }
    public void setAffectedDocumentTypes(String affectedDocumentTypes) { this.affectedDocumentTypes = affectedDocumentTypes; }

    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }

    public String getPreviousDecisionId() { return previousDecisionId; }
    public void setPreviousDecisionId(String previousDecisionId) { this.previousDecisionId = previousDecisionId; }

    public Instant getDecidedAt() { return decidedAt; }
    public void setDecidedAt(Instant decidedAt) { this.decidedAt = decidedAt; }
}

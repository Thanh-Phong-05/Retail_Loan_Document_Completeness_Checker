package com.example.retail_loan_document_completeness_checker.models;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.annotations.Nationalized;

// [SUB-104.2] Bảng Applications lưu hồ sơ
@Entity
@Table(name = "Applications")
public class Application {

    @Id
    @Column(name = "application_id", length = 50)
    private String applicationId;

    @Column(name = "lender_id", length = 50)
    private String lenderId = "LENDER_DEFAULT";

    @Column(name = "product_type", nullable = false, length = 100)
    private String productType;

    @Nationalized
    @Column(name = "applicant_name", nullable = false, length = 200)
    private String applicantName;

    // Trusted identity subject, independent of the editable applicant/display name.
    // NULL means legacy/unassigned: a customer must never claim it by matching a name.
    @org.hibernate.annotations.Nationalized
    @Column(name = "owner_subject", length = 200)
    private String ownerSubject;

    @Column(name = "submission_date")
    private LocalDate submissionDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "completeness_status", length = 40)
    private CompletenessStatus completenessStatus;

    @Column(name = "ai_auto_approve_blocked")
    private Boolean aiAutoApproveBlocked = Boolean.TRUE;

    @Enumerated(EnumType.STRING)
    @Column(name = "stale_reason_code", length = 50)
    private StaleReasonCode staleReasonCode;

    @Nationalized
    @Column(name = "stale_reason_detail", length = 500)
    private String staleReasonDetail;

    @Column(name = "stale_at")
    private Instant staleAt;

    @Column(name = "affected_document_types", length = 300)
    private String affectedDocumentTypes;

    @Column(name = "reopen_required_confirmation")
    private Boolean reopenRequiredConfirmation;

    @OneToMany(mappedBy = "application", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<DossierVersion> dossierVersions = new ArrayList<>();

    public Application() {}

    public String getApplicationId() { return applicationId; }
    public void setApplicationId(String applicationId) { this.applicationId = applicationId; }

    public boolean hasAssignedLender() {
        return lenderId != null && !lenderId.isBlank();
    }

    public String getLenderId() {
        return (lenderId == null || lenderId.isBlank()) ? "LENDER_DEFAULT" : lenderId;
    }
    public void setLenderId(String lenderId) {
        this.lenderId = (lenderId == null || lenderId.isBlank()) ? "LENDER_DEFAULT" : lenderId.trim().toUpperCase();
    }

    public String getProductType() { return productType; }
    public void setProductType(String productType) { this.productType = productType; }

    public String getApplicantName() { return applicantName; }
    public void setApplicantName(String applicantName) { this.applicantName = applicantName; }

    public String getOwnerSubject() { return ownerSubject; }
    public void setOwnerSubject(String ownerSubject) { this.ownerSubject = ownerSubject; }

    public LocalDate getSubmissionDate() { return submissionDate; }
    public void setSubmissionDate(LocalDate submissionDate) { this.submissionDate = submissionDate; }

    public CompletenessStatus getCompletenessStatus() { return completenessStatus; }
    public void setCompletenessStatus(CompletenessStatus completenessStatus) { this.completenessStatus = completenessStatus; }

    public boolean isAiAutoApproveBlocked() {
        return aiAutoApproveBlocked == null || aiAutoApproveBlocked;
    }
    public void setAiAutoApproveBlocked(Boolean aiAutoApproveBlocked) {
        this.aiAutoApproveBlocked = aiAutoApproveBlocked == null ? Boolean.TRUE : aiAutoApproveBlocked;
    }

    public StaleReasonCode getStaleReasonCode() { return staleReasonCode; }
    public void setStaleReasonCode(StaleReasonCode staleReasonCode) { this.staleReasonCode = staleReasonCode; }

    public String getStaleReasonDetail() { return staleReasonDetail; }
    public void setStaleReasonDetail(String staleReasonDetail) { this.staleReasonDetail = staleReasonDetail; }

    public Instant getStaleAt() { return staleAt; }
    public void setStaleAt(Instant staleAt) { this.staleAt = staleAt; }

    public String getAffectedDocumentTypes() { return affectedDocumentTypes; }
    public void setAffectedDocumentTypes(String affectedDocumentTypes) { this.affectedDocumentTypes = affectedDocumentTypes; }

    public boolean requiresReopen() {
        return completenessStatus == CompletenessStatus.STALE || Boolean.TRUE.equals(reopenRequiredConfirmation);
    }

    public Boolean getReopenRequiredConfirmation() { return reopenRequiredConfirmation; }
    public void setReopenRequiredConfirmation(Boolean reopenRequiredConfirmation) { this.reopenRequiredConfirmation = reopenRequiredConfirmation; }

    public void clearActiveStaleState() {
        this.staleReasonCode = null;
        this.staleReasonDetail = null;
        this.staleAt = null;
        this.affectedDocumentTypes = null;
        this.reopenRequiredConfirmation = false;
    }

    public List<DossierVersion> getDossierVersions() { return dossierVersions; }

    public void addDossierVersion(DossierVersion dossierVersion) {
        dossierVersions.add(dossierVersion);
        dossierVersion.setApplication(this);
    }
}

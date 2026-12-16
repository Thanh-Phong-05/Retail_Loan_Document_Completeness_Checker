package com.example.retail_loan_document_completeness_checker.models;

import jakarta.persistence.*;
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

    @OneToMany(mappedBy = "application", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<DossierVersion> dossierVersions = new ArrayList<>();

    public Application() {}

    public String getApplicationId() { return applicationId; }
    public void setApplicationId(String applicationId) { this.applicationId = applicationId; }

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

    public List<DossierVersion> getDossierVersions() { return dossierVersions; }

    public void addDossierVersion(DossierVersion dossierVersion) {
        dossierVersions.add(dossierVersion);
        dossierVersion.setApplication(this);
    }
}
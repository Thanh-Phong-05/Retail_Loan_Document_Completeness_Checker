package com.example.retail_loan_document_completeness_checker.models;

import jakarta.persistence.*;
import org.hibernate.annotations.Nationalized;

import java.time.Instant;

@Entity
@Table(name = "ExceptionRequests")
public class ExceptionRequest {

    @Id
    @Column(name = "exception_id", length = 50)
    private String exceptionId;

    @Column(name = "application_id", nullable = false, length = 50)
    private String applicationId;

    @Column(name = "dossier_version", nullable = false)
    private int dossierVersion;

    @Column(name = "lender_id", nullable = false, length = 50)
    private String lenderId = "LENDER_DEFAULT";

    @Column(name = "exception_type", nullable = false, length = 60)
    private String exceptionType;

    @Nationalized
    @Column(name = "justification", nullable = false, length = 1000)
    private String justification;

    // PENDING_APPROVAL | APPROVED | REJECTED | EXPIRED
    @Column(name = "status", nullable = false, length = 30)
    private String status = "PENDING_APPROVAL";

    @Nationalized
    @Column(name = "maker_user_id", nullable = false, length = 200)
    private String makerUserId;

    @Column(name = "maker_role", nullable = false, length = 50)
    private String makerRole;

    @Column(name = "maker_submitted_at", nullable = false)
    private Instant makerSubmittedAt;

    @Nationalized
    @Column(name = "checker_user_id", length = 200)
    private String checkerUserId;

    @Column(name = "checker_role", length = 50)
    private String checkerRole;

    @Nationalized
    @Column(name = "checker_comment", length = 1000)
    private String checkerComment;

    @Column(name = "checker_decided_at")
    private Instant checkerDecidedAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "snapshot_sha256", length = 64)
    private String snapshotSha256;

    public ExceptionRequest() {}

    public String getExceptionId() { return exceptionId; }
    public void setExceptionId(String exceptionId) { this.exceptionId = exceptionId; }

    public String getApplicationId() { return applicationId; }
    public void setApplicationId(String applicationId) { this.applicationId = applicationId; }

    public int getDossierVersion() { return dossierVersion; }
    public void setDossierVersion(int dossierVersion) { this.dossierVersion = dossierVersion; }

    public String getLenderId() { return lenderId; }
    public void setLenderId(String lenderId) { this.lenderId = lenderId; }

    public String getExceptionType() { return exceptionType; }
    public void setExceptionType(String exceptionType) { this.exceptionType = exceptionType; }

    public String getJustification() { return justification; }
    public void setJustification(String justification) { this.justification = justification; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getMakerUserId() { return makerUserId; }
    public void setMakerUserId(String makerUserId) { this.makerUserId = makerUserId; }

    public String getMakerRole() { return makerRole; }
    public void setMakerRole(String makerRole) { this.makerRole = makerRole; }

    public Instant getMakerSubmittedAt() { return makerSubmittedAt; }
    public void setMakerSubmittedAt(Instant makerSubmittedAt) { this.makerSubmittedAt = makerSubmittedAt; }

    public String getCheckerUserId() { return checkerUserId; }
    public void setCheckerUserId(String checkerUserId) { this.checkerUserId = checkerUserId; }

    public String getCheckerRole() { return checkerRole; }
    public void setCheckerRole(String checkerRole) { this.checkerRole = checkerRole; }

    public String getCheckerComment() { return checkerComment; }
    public void setCheckerComment(String checkerComment) { this.checkerComment = checkerComment; }

    public Instant getCheckerDecidedAt() { return checkerDecidedAt; }
    public void setCheckerDecidedAt(Instant checkerDecidedAt) { this.checkerDecidedAt = checkerDecidedAt; }

    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }

    public String getSnapshotSha256() { return snapshotSha256; }
    public void setSnapshotSha256(String snapshotSha256) { this.snapshotSha256 = snapshotSha256; }
}
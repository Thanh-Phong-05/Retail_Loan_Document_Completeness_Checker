package com.example.retail_loan_document_completeness_checker.models;

import jakarta.persistence.*;
import org.hibernate.annotations.Nationalized;

import java.time.Instant;

@Entity
@Table(name = "DossierDecisionHistory")
public class DossierDecisionHistory {

    @Id
    @Column(name = "decision_id", length = 50)
    private String decisionId;

    @Column(name = "application_id", nullable = false, length = 50)
    private String applicationId;

    @Column(name = "dossier_version", nullable = false)
    private int dossierVersion;

    @Column(name = "lender_id", nullable = false, length = 50)
    private String lenderId = "LENDER_DEFAULT";

    // SNAPSHOT_VERIFIED | EXCEPTION_REQUESTED | EXCEPTION_APPROVED | EXCEPTION_REJECTED | MARKED_STALE | REOPENED | DOSSIER_CONFIRMED
    @Column(name = "decision_type", nullable = false, length = 40)
    private String decisionType;

    @Nationalized
    @Column(name = "actor_id", nullable = false, length = 200)
    private String actorId;

    @Column(name = "actor_role", nullable = false, length = 50)
    private String actorRole;

    @Column(name = "reason_code", length = 100)
    private String reasonCode;

    @Nationalized
    @Column(name = "comment", length = 1000)
    private String comment;

    @Column(name = "snapshot_sha256", length = 64)
    private String snapshotSha256;

    @Column(name = "camunda_variable_sent", length = 200)
    private String camundaVariableSent;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public DossierDecisionHistory() {}

    public String getDecisionId() { return decisionId; }
    public void setDecisionId(String decisionId) { this.decisionId = decisionId; }

    public String getApplicationId() { return applicationId; }
    public void setApplicationId(String applicationId) { this.applicationId = applicationId; }

    public int getDossierVersion() { return dossierVersion; }
    public void setDossierVersion(int dossierVersion) { this.dossierVersion = dossierVersion; }

    public String getLenderId() { return lenderId; }
    public void setLenderId(String lenderId) { this.lenderId = lenderId; }

    public String getDecisionType() { return decisionType; }
    public void setDecisionType(String decisionType) { this.decisionType = decisionType; }

    public String getActorId() { return actorId; }
    public void setActorId(String actorId) { this.actorId = actorId; }

    public String getActorRole() { return actorRole; }
    public void setActorRole(String actorRole) { this.actorRole = actorRole; }

    public String getReasonCode() { return reasonCode; }
    public void setReasonCode(String reasonCode) { this.reasonCode = reasonCode; }

    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }

    public String getSnapshotSha256() { return snapshotSha256; }
    public void setSnapshotSha256(String snapshotSha256) { this.snapshotSha256 = snapshotSha256; }

    public String getCamundaVariableSent() { return camundaVariableSent; }
    public void setCamundaVariableSent(String camundaVariableSent) { this.camundaVariableSent = camundaVariableSent; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
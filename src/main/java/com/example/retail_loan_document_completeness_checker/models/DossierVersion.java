package com.example.retail_loan_document_completeness_checker.models;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(
        name = "DossierVersions",
        uniqueConstraints = @UniqueConstraint(
                name = "UQ_DossierVersions_ApplicationVersion",
                columnNames = {"application_id", "version_number"}
        )
)
public class DossierVersion {

    @Id
    @Column(name = "dossier_version_id", length = 50)
    private String dossierVersionId;

    @Column(name = "evidence_policy", length = 512, updatable = false)
    private String evidencePolicy;

    public String getEvidencePolicy() { return evidencePolicy; }
    public void setEvidencePolicy(String value) { evidencePolicy = value; }

    // An import declaration can invalidate readiness, but never supplies the lender's rules.
    @Column(name = "manifest_policy_version_hash", length = 64, updatable = false)
    private String manifestPolicyVersionHash;

    public String getManifestPolicyVersionHash() { return manifestPolicyVersionHash; }
    public void setManifestPolicyVersionHash(String hash) { this.manifestPolicyVersionHash = hash; }

    @Column(name = "version_number", nullable = false)
    private int versionNumber;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "application_id", nullable = false)
    private Application application;

    @org.hibernate.annotations.BatchSize(size = 100)
    @OneToMany(mappedBy = "dossierVersion", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<DocumentFile> documents = new ArrayList<>();

    @jakarta.persistence.Convert(converter = IntakeInventory.Converter.class)
    @Column(name = "intake_inventory", length = 4000)
    private IntakeInventory intakeInventory;

    @Column(name = "upload_request_id", length = 32, updatable = false)
    private String uploadRequestId;

    public void setUploadRequestId(String id) { this.uploadRequestId = id; }

    public IntakeInventory getIntakeInventory() { return intakeInventory; }
    public void setIntakeInventory(IntakeInventory inventory) { this.intakeInventory = inventory; }

    public boolean hasBlockedInput() {
        return intakeInventory != null && intakeInventory.incomplete();
    }

    // Null on legacy versions means no approved retention classification is recorded.
    @Column(name = "retention_class", length = 50)
    private String retentionClass;

    @Column(name = "deletion_or_hold_state", length = 24)
    private String deletionOrHoldState;

    public String getRetentionClass() { return retentionClass; }
    public String getDeletionOrHoldState() { return deletionOrHoldState; }

    public boolean blocksEvidenceExport() {
        return deletionOrHoldState != null && !"ACTIVE".equals(deletionOrHoldState)
                && !"HOLD".equals(deletionOrHoldState);
    }

    /** Deletes only the export entitlement. Never removes a document or a signed decision. */
    public void updateExportRetention(String classification, String next) {
        if (classification == null || !classification.matches("[A-Z][A-Z0-9_-]{0,49}")
                || (retentionClass != null && !retentionClass.equals(classification))) {
            throw new IllegalArgumentException("Invalid or conflicting retention classification");
        }
        if (blocksEvidenceExport() || !("ACTIVE".equals(next) || "HOLD".equals(next) || "SOFT_DELETED".equals(next))
                || ("HOLD".equals(deletionOrHoldState) && !"HOLD".equals(next))
                || ("SOFT_DELETED".equals(next) && !"ACTIVE".equals(deletionOrHoldState))) {
            throw new IllegalStateException("Retention transition not permitted");
        }
        retentionClass = classification;
        deletionOrHoldState = next;
    }

    public DossierVersion() {}

    public String getDossierVersionId() { return dossierVersionId; }
    public void setDossierVersionId(String dossierVersionId) { this.dossierVersionId = dossierVersionId; }

    public int getVersionNumber() { return versionNumber; }
    public void setVersionNumber(int versionNumber) { this.versionNumber = versionNumber; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Application getApplication() { return application; }
    public void setApplication(Application application) { this.application = application; }

    public List<DocumentFile> getDocuments() { return documents; }

    public void addDocument(DocumentFile document) {
        documents.add(document);
        document.setDossierVersion(this);
    }
}

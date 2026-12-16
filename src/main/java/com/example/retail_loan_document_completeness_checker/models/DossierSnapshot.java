package com.example.retail_loan_document_completeness_checker.models;

import jakarta.persistence.*;
import org.hibernate.annotations.Nationalized;

import java.time.Instant;

@Entity
@Table(
        name = "DossierSnapshots",
        uniqueConstraints = @UniqueConstraint(
                name = "UQ_DossierSnapshots_AppVersion",
                columnNames = {"application_id", "dossier_version"}
        )
)
public class DossierSnapshot {

    @Id
    @Column(name = "snapshot_id", length = 50)
    private String snapshotId;

    @Column(name = "application_id", nullable = false, length = 50)
    private String applicationId;

    @Column(name = "dossier_version", nullable = false)
    private int dossierVersion;

    @Column(name = "lender_id", nullable = false, length = 50)
    private String lenderId = "LENDER_DEFAULT";

    @Column(name = "snapshot_sha256", nullable = false, length = 64)
    private String snapshotSha256;

    @Column(name = "files_manifest_sha256", nullable = false, length = 64)
    private String filesManifestSha256;

    @Column(name = "fields_manifest_sha256", nullable = false, length = 64)
    private String fieldsManifestSha256;

    @Nationalized
    @Column(name = "canonical_payload", length = 4000)
    private String canonicalPayload;

    @Nationalized
    @Column(name = "sealed_by", nullable = false, length = 200)
    private String sealedBy;

    @Column(name = "sealed_at", nullable = false)
    private Instant sealedAt;

    @Column(name = "status", nullable = false, length = 30)
    private String status = "SEALED";

    public DossierSnapshot() {}

    public String getSnapshotId() { return snapshotId; }
    public void setSnapshotId(String snapshotId) { this.snapshotId = snapshotId; }

    public String getApplicationId() { return applicationId; }
    public void setApplicationId(String applicationId) { this.applicationId = applicationId; }

    public int getDossierVersion() { return dossierVersion; }
    public void setDossierVersion(int dossierVersion) { this.dossierVersion = dossierVersion; }

    public String getLenderId() { return lenderId; }
    public void setLenderId(String lenderId) { this.lenderId = lenderId; }

    public String getSnapshotSha256() { return snapshotSha256; }
    public void setSnapshotSha256(String snapshotSha256) { this.snapshotSha256 = snapshotSha256; }

    public String getFilesManifestSha256() { return filesManifestSha256; }
    public void setFilesManifestSha256(String filesManifestSha256) { this.filesManifestSha256 = filesManifestSha256; }

    public String getFieldsManifestSha256() { return fieldsManifestSha256; }
    public void setFieldsManifestSha256(String fieldsManifestSha256) { this.fieldsManifestSha256 = fieldsManifestSha256; }

    public String getCanonicalPayload() { return canonicalPayload; }
    public void setCanonicalPayload(String canonicalPayload) { this.canonicalPayload = canonicalPayload; }

    public String getSealedBy() { return sealedBy; }
    public void setSealedBy(String sealedBy) { this.sealedBy = sealedBy; }

    public Instant getSealedAt() { return sealedAt; }
    public void setSealedAt(Instant sealedAt) { this.sealedAt = sealedAt; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
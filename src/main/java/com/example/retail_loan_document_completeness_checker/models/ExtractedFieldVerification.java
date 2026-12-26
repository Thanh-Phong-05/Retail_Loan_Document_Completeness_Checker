package com.example.retail_loan_document_completeness_checker.models;

import jakarta.persistence.*;
import org.hibernate.annotations.Nationalized;

import java.time.Instant;

@Entity
@Table(
        name = "ExtractedFieldVerifications",
        uniqueConstraints = @UniqueConstraint(
                name = "UQ_ExtractedFields_AppVersionKey",
                columnNames = {"application_id", "dossier_version", "field_key"}
        )
)
public class ExtractedFieldVerification {

    @Id
    @Column(name = "field_verification_id", length = 50)
    private String fieldVerificationId;

    @Column(name = "field_revision")
    private Long fieldRevision;

    public long getFieldRevision() {
        // Legacy rows that already carry a decision must be reloaded before another edit.
        if (fieldRevision != null) return fieldRevision;
        return verifiedAt == null && verifiedBy == null && verifiedValue == null
                && (verificationStatus == null || "UNVERIFIED".equals(verificationStatus)) ? 0L : 1L;
    }

    public void advanceRevision() {
        fieldRevision = Math.incrementExact(getFieldRevision());
    }

    @Column(name = "application_id", nullable = false, length = 50)
    private String applicationId;

    @Column(name = "dossier_version", nullable = false)
    private int dossierVersion;

    @Column(name = "lender_id", nullable = false, length = 50)
    private String lenderId = "LENDER_DEFAULT";

    @Column(name = "file_id", length = 50)
    private String fileId;

    @Column(name = "doc_type", length = 50)
    private String docType;

    @Column(name = "field_key", nullable = false, length = 100)
    private String fieldKey;

    @Nationalized
    @Column(name = "field_label", length = 200)
    private String fieldLabel;

    // Lớp 1: Giá trị gốc AI bóc tách nguyên bản từ tài liệu
    @Nationalized
    @Column(name = "raw_value", length = 1000)
    private String rawValue;

    // Lớp 2: Giá trị đã chuẩn hóa định dạng (ngày ISO, số tiền, số CCCD...)
    @Nationalized
    @Column(name = "normalized_value", length = 1000)
    private String normalizedValue;

    // Lớp 3: Giá trị cuối cùng do cán bộ thẩm định xác nhận/chỉnh sửa (NULL cho tới khi người duyệt)
    @Nationalized
    @Column(name = "verified_value", length = 1000)
    private String verifiedValue;

    // UNVERIFIED | VERIFIED | MODIFIED | REJECTED
    @Column(name = "verification_status", nullable = false, length = 30)
    private String verificationStatus = "UNVERIFIED";

    // Số trang trên PDF để Frontend bấm nhảy thẳng tới vị trí đối chiếu
    @Column(name = "page_number")
    private Integer pageNumber;

    @Column(name = "confidence")
    private Double confidence;

    @Nationalized
    @Column(name = "verified_by", length = 200)
    private String verifiedBy;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public ExtractedFieldVerification() {}

    public String getFieldVerificationId() { return fieldVerificationId; }
    public void setFieldVerificationId(String fieldVerificationId) { this.fieldVerificationId = fieldVerificationId; }

    public String getApplicationId() { return applicationId; }
    public void setApplicationId(String applicationId) { this.applicationId = applicationId; }

    public int getDossierVersion() { return dossierVersion; }
    public void setDossierVersion(int dossierVersion) { this.dossierVersion = dossierVersion; }

    public String getLenderId() { return (lenderId == null || lenderId.isBlank()) ? "LENDER_DEFAULT" : lenderId; }
    public void setLenderId(String lenderId) { this.lenderId = (lenderId == null || lenderId.isBlank()) ? "LENDER_DEFAULT" : lenderId; }

    public String getFileId() { return fileId; }
    public void setFileId(String fileId) { this.fileId = fileId; }

    public String getDocType() { return docType; }
    public void setDocType(String docType) { this.docType = docType; }

    public String getFieldKey() { return fieldKey; }
    public void setFieldKey(String fieldKey) { this.fieldKey = fieldKey; }

    public String getFieldLabel() { return fieldLabel; }
    public void setFieldLabel(String fieldLabel) { this.fieldLabel = fieldLabel; }

    public String getRawValue() { return rawValue; }
    public void setRawValue(String rawValue) { this.rawValue = rawValue; }

    public String getNormalizedValue() { return normalizedValue; }
    public void setNormalizedValue(String normalizedValue) { this.normalizedValue = normalizedValue; }

    public String getVerifiedValue() { return verifiedValue; }
    public void setVerifiedValue(String verifiedValue) { this.verifiedValue = verifiedValue; }

    public String getVerificationStatus() { return verificationStatus; }
    public void setVerificationStatus(String verificationStatus) { this.verificationStatus = verificationStatus; }

    public Integer getPageNumber() { return pageNumber; }
    public void setPageNumber(Integer pageNumber) { this.pageNumber = pageNumber; }

    public Double getConfidence() { return confidence; }
    public void setConfidence(Double confidence) { this.confidence = confidence; }

    public String getVerifiedBy() { return verifiedBy; }
    public void setVerifiedBy(String verifiedBy) { this.verifiedBy = verifiedBy; }

    public Instant getVerifiedAt() { return verifiedAt; }
    public void setVerifiedAt(Instant verifiedAt) { this.verifiedAt = verifiedAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}

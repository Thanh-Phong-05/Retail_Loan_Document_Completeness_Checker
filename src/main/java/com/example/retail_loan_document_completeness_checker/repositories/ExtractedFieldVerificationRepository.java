package com.example.retail_loan_document_completeness_checker.repositories;

import com.example.retail_loan_document_completeness_checker.models.ExtractedFieldVerification;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ExtractedFieldVerificationRepository extends JpaRepository<ExtractedFieldVerification, String> {

    List<ExtractedFieldVerification> findByApplicationIdAndDossierVersionOrderByPageNumberAscFieldKeyAsc(
            String applicationId,
            int dossierVersion
    );

    Optional<ExtractedFieldVerification> findByApplicationIdAndDossierVersionAndFieldKey(
            String applicationId,
            int dossierVersion,
            String fieldKey
    );

    boolean existsByApplicationIdAndDossierVersionAndVerificationStatus(
            String applicationId,
            int dossierVersion,
            String verificationStatus
    );

    long countByApplicationIdAndDossierVersion(String applicationId, int dossierVersion);
}
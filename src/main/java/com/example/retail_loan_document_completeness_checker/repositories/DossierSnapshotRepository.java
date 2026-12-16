package com.example.retail_loan_document_completeness_checker.repositories;

import com.example.retail_loan_document_completeness_checker.models.DossierSnapshot;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface DossierSnapshotRepository extends JpaRepository<DossierSnapshot, String> {

    Optional<DossierSnapshot> findByApplicationIdAndDossierVersion(String applicationId, int dossierVersion);
}
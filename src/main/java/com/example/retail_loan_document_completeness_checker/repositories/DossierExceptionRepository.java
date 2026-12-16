package com.example.retail_loan_document_completeness_checker.repositories;

import com.example.retail_loan_document_completeness_checker.models.DossierException;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DossierExceptionRepository extends JpaRepository<DossierException, String> {
    List<DossierException> findByApplicationIdOrderByCreatedAtDesc(String applicationId);
}

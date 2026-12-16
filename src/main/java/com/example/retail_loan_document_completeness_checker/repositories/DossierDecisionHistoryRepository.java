package com.example.retail_loan_document_completeness_checker.repositories;

import com.example.retail_loan_document_completeness_checker.models.DossierDecisionHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DossierDecisionHistoryRepository extends JpaRepository<DossierDecisionHistory, String> {

    List<DossierDecisionHistory> findByApplicationIdOrderByCreatedAtDesc(String applicationId);
}
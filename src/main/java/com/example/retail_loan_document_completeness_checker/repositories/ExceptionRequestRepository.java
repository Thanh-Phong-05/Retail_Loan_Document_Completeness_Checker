package com.example.retail_loan_document_completeness_checker.repositories;

import com.example.retail_loan_document_completeness_checker.models.ExceptionRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ExceptionRequestRepository extends JpaRepository<ExceptionRequest, String> {

    List<ExceptionRequest> findByApplicationIdOrderByMakerSubmittedAtDesc(String applicationId);

    Optional<ExceptionRequest> findByExceptionIdAndApplicationId(String exceptionId, String applicationId);

    boolean existsByApplicationIdAndDossierVersionAndStatus(String applicationId, int dossierVersion, String status);
}
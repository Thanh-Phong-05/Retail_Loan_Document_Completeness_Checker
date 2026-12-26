package com.example.retail_loan_document_completeness_checker.repositories;

import com.example.retail_loan_document_completeness_checker.models.ExceptionRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ExceptionRequestRepository extends JpaRepository<ExceptionRequest, String> {
    @Query("select distinct x.applicationId from ExceptionRequest x where x.status in :states and x.expiresAt < :cutoff")
    List<String> findDueApplicationIds(@Param("states") List<String> states,
                                       @Param("cutoff") Instant cutoff);


    List<ExceptionRequest> findByApplicationIdOrderByMakerSubmittedAtDesc(String applicationId);

    List<ExceptionRequest> findByApplicationIdAndDossierVersionOrderByMakerSubmittedAtDesc(
            String applicationId, int dossierVersion);

    Optional<ExceptionRequest> findByExceptionIdAndApplicationId(String exceptionId, String applicationId);

    boolean existsByApplicationIdAndDossierVersionAndStatus(String applicationId, int dossierVersion, String status);
}

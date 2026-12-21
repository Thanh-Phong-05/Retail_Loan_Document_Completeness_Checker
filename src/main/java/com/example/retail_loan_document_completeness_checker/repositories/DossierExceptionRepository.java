package com.example.retail_loan_document_completeness_checker.repositories;

import com.example.retail_loan_document_completeness_checker.models.DossierException;
import org.springframework.data.jpa.repository.JpaRepository;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface DossierExceptionRepository extends JpaRepository<DossierException, String> {
    @Query("select distinct x.applicationId from DossierException x where x.status in :states and x.expiresAt < :cutoff")
    List<String> findDueApplicationIds(@Param("states") List<DossierException.Status> states,
                                       @Param("cutoff") Instant cutoff);

    List<DossierException> findByApplicationIdOrderByCreatedAtDesc(String applicationId);
}

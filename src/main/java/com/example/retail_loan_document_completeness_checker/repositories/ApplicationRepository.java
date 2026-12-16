package com.example.retail_loan_document_completeness_checker.repositories;

import com.example.retail_loan_document_completeness_checker.models.Application;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ApplicationRepository extends JpaRepository<Application, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select application from Application application where application.applicationId = :applicationId")
    Optional<Application> findByIdForUpdate(@Param("applicationId") String applicationId);

    List<Application> findByApplicantNameContainingIgnoreCase(String applicantName);

    @Query("select a from Application a where coalesce(a.lenderId, 'LENDER_DEFAULT') = :lenderId")
    List<Application> findAllByLenderId(@Param("lenderId") String lenderId);

    @Query("select a from Application a where coalesce(a.lenderId, 'LENDER_DEFAULT') = :lenderId and lower(a.applicantName) like lower(concat('%', :applicantName, '%'))")
    List<Application> findAllByLenderIdAndApplicantName(@Param("lenderId") String lenderId, @Param("applicantName") String applicantName);
}
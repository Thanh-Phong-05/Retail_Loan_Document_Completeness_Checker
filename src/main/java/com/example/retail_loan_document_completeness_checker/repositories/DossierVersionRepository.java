package com.example.retail_loan_document_completeness_checker.repositories;

import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface DossierVersionRepository extends JpaRepository<DossierVersion, String> {

    Optional<DossierVersion> findFirstByApplicationApplicationIdOrderByVersionNumberDesc(
            String applicationId
    );

    boolean existsByApplicationApplicationIdAndUploadRequestId(String applicationId, String uploadRequestId);

    @Query("""
            select v from DossierVersion v join fetch v.application a
            where (upper(trim(a.lenderId)) = :lender or
                   (:lender = 'LENDER_DEFAULT' and (a.lenderId is null or trim(a.lenderId) = ''
                    or upper(trim(a.lenderId)) = 'DEFAULT_LENDER')))
              and (:owner is null or a.ownerSubject = :owner)
              and (:name is null or locate(lower(:name), lower(a.applicantName)) > 0)
              and v.versionNumber = (select max(latest.versionNumber) from DossierVersion latest
                                     where latest.application = a)
            order by v.createdAt desc, a.applicationId
            """)
    List<DossierVersion> findLatestVisible(@Param("lender") String lender, @Param("owner") String owner,
                                           @Param("name") String name, Pageable pageable);

    @EntityGraph(attributePaths = {"documents"})
    Optional<DossierVersion> findByApplicationApplicationIdAndVersionNumber(
            String applicationId,
            int versionNumber
    );

    @Query("""
            select version
            from DossierVersion version
            join fetch version.application application
            where application.applicationId in :applicationIds
              and version.versionNumber = (
                  select max(latest.versionNumber)
                  from DossierVersion latest
                  where latest.application.applicationId = application.applicationId
              )
            """)
    List<DossierVersion> findLatestVersionsByApplicationIds(
            @Param("applicationIds") List<String> applicationIds
    );
}

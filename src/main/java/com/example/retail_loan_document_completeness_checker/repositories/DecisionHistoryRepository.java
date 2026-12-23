
package com.example.retail_loan_document_completeness_checker.repositories;

import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DecisionHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DecisionHistoryRepository extends JpaRepository<DecisionHistory, String> {

    List<DecisionHistory> findByApplicationApplicationIdInOrderByDecidedAtDesc(
            List<String> applicationIds
    );

    List<DecisionHistory> findByApplicationApplicationIdOrderByDecidedAtDesc(
            String applicationId
    );

    List<DecisionHistory> findByApplicationApplicationIdAndLenderIdOrderByDecidedAtDesc(
            String applicationId,
            String lenderId
    );

    Optional<DecisionHistory> findFirstByApplicationApplicationIdAndDecisionStatusOrderByDecidedAtDesc(
            String applicationId,
            CompletenessStatus decisionStatus
    );

    long countByApplicationApplicationIdAndDecisionStatus(
            String applicationId,
            CompletenessStatus decisionStatus
    );
}

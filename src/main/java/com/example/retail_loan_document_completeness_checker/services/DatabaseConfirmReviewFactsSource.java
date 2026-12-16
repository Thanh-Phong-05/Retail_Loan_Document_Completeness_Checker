package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.DocStatus;
import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

@Service
@Profile("!test")
public class DatabaseConfirmReviewFactsSource implements ConfirmReviewFactsSource {

    private final ApplicationRepository applicationRepository;
    private final DossierVersionRepository dossierVersionRepository;

    public DatabaseConfirmReviewFactsSource(ApplicationRepository applicationRepository,
                                            DossierVersionRepository dossierVersionRepository) {
        this.applicationRepository = applicationRepository;
        this.dossierVersionRepository = dossierVersionRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public ReviewFacts read(String applicationId, long dossierVersion) {
        Application application = applicationRepository.findById(applicationId).orElse(null);
        if (application == null) {
            return null;
        }
        DossierVersion version = dossierVersionRepository
                .findFirstByApplicationApplicationIdOrderByVersionNumberDesc(applicationId)
                .orElse(null);
        if (version == null || version.getVersionNumber() != dossierVersion) {
            return null;
        }

        String manifestHash = "db-manifest-" + version.getDossierVersionId();
        String contextVersion = "v" + dossierVersion;
        Instant now = Instant.now();
        Instant importTime = version.getCreatedAt() != null ? version.getCreatedAt() : now.minusSeconds(60);
        Instant asOf = importTime;
        Instant validUntil = importTime.plus(Duration.ofDays(30));

        ConfirmEligibilityService.SnapshotFacts snapshot = new ConfirmEligibilityService.SnapshotFacts(
                applicationId,
                dossierVersion,
                manifestHash,
                contextVersion,
                importTime,
                asOf,
                validUntil,
                true,
                true,
                true,
                true
        );

        List<DocumentFile> documents = version.getDocuments();
        List<ConfirmEligibilityService.RequirementFact> requirements;
        if (documents == null || documents.isEmpty()) {
            requirements = List.of(new ConfirmEligibilityService.RequirementFact(
                    "DOSSIER_DOCUMENTS",
                    ConfirmEligibilityService.Applicability.APPLICABLE,
                    null,
                    ConfirmEligibilityService.EvidenceState.MISSING,
                    List.of(),
                    ConfirmEligibilityService.ExceptionState.NONE
            ));
        } else {
            requirements = documents.stream()
                    .sorted(Comparator.comparing(DocumentFile::getFileId, Comparator.nullsLast(String::compareTo)))
                    .map(this::toRequirementFact)
                    .toList();
        }

        ConfirmEligibilityService.ChecklistFacts checklist = new ConfirmEligibilityService.ChecklistFacts(
                applicationId,
                dossierVersion,
                manifestHash,
                contextVersion,
                "1.0",
                true,
                requirements
        );

        return new ReviewFacts(dossierVersion, snapshot, checklist);
    }

    private ConfirmEligibilityService.RequirementFact toRequirementFact(DocumentFile document) {
        DocType effectiveType = document.getReviewerOverrideDocType() != null
                ? document.getReviewerOverrideDocType()
                : document.getDocType();
        boolean classified = effectiveType != null && effectiveType != DocType.UNKNOWN;
        boolean reviewerAccepted = "ACCEPTED".equalsIgnoreCase(document.getReviewerDecision());
        boolean reviewerRejected = "REJECTED".equalsIgnoreCase(document.getReviewerDecision());
        boolean valid = !reviewerRejected && (reviewerAccepted || document.getStatus() == DocStatus.VALID);

        if (classified && valid) {
            return new ConfirmEligibilityService.RequirementFact(
                    document.getFileId(),
                    ConfirmEligibilityService.Applicability.APPLICABLE,
                    null,
                    ConfirmEligibilityService.EvidenceState.ACCEPTED,
                    List.of(document.getFileId()),
                    ConfirmEligibilityService.ExceptionState.NONE
            );
        }

        ConfirmEligibilityService.EvidenceState evidenceState;
        if (reviewerRejected) {
            evidenceState = ConfirmEligibilityService.EvidenceState.FAILED;
        } else if (document.getStatus() == DocStatus.PENDING) {
            evidenceState = ConfirmEligibilityService.EvidenceState.PENDING;
        } else if (!classified) {
            evidenceState = ConfirmEligibilityService.EvidenceState.UNVERIFIED;
        } else {
            evidenceState = ConfirmEligibilityService.EvidenceState.FAILED;
        }

        return new ConfirmEligibilityService.RequirementFact(
                document.getFileId(),
                ConfirmEligibilityService.Applicability.APPLICABLE,
                null,
                evidenceState,
                List.of(),
                ConfirmEligibilityService.ExceptionState.NONE
        );
    }
}
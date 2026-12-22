package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.models.DossierException;
import com.example.retail_loan_document_completeness_checker.repositories.DossierExceptionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ExceptionRequestRepository;
import com.example.retail_loan_document_completeness_checker.security.PiiMaskingUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;

@Component
@ConditionalOnProperty(name = "app.stale.expiry-scan-enabled", havingValue = "true", matchIfMissing = true)
public class DossierExpiryScheduler {
    private static final Logger LOG = LoggerFactory.getLogger(DossierExpiryScheduler.class);
    private final DossierExceptionRepository legacy;
    private final ExceptionRequestRepository requests;
    private final DossierStaleService staleService;

    public DossierExpiryScheduler(DossierExceptionRepository legacy, ExceptionRequestRepository requests,
                                  DossierStaleService staleService) {
        this.legacy = legacy;
        this.requests = requests;
        this.staleService = staleService;
    }

    @Scheduled(fixedDelayString = "${app.stale.expiry-scan-interval-ms:300000}")
    public void scanAllExpiredExceptions() {
        Instant now = Instant.now();
        var ids = new LinkedHashSet<>(legacy.findDueApplicationIds(
                List.of(DossierException.Status.PENDING, DossierException.Status.APPROVED), now));
        ids.addAll(requests.findDueApplicationIds(List.of("PENDING_APPROVAL", "APPROVED"), now));
        for (String id : ids) {
            try {
                // Cross the Spring proxy so each dossier has its own transaction and row lock.
                staleService.checkAndMarkExpiredExceptions(id, null);
            } catch (RuntimeException failure) {
                LOG.warn("Exception expiry scan failed for {} ({})",
                        PiiMaskingUtil.maskText(id), failure.getClass().getSimpleName());
            }
        }
    }
}

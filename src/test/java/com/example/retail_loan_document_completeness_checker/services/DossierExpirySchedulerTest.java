package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.repositories.DossierExceptionRepository;
import com.example.retail_loan_document_completeness_checker.repositories.ExceptionRequestRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class DossierExpirySchedulerTest {
    @Test
    void scansEachDueDossierOnceAndContinuesAfterOneFails() {
        var legacy = mock(DossierExceptionRepository.class);
        var governance = mock(ExceptionRequestRepository.class);
        var service = mock(DossierStaleService.class);
        when(legacy.findDueApplicationIds(any(), any())).thenReturn(List.of("A", "B"));
        when(governance.findDueApplicationIds(any(), any())).thenReturn(List.of("B", "C"));
        when(service.checkAndMarkExpiredExceptions("A", null)).thenThrow(new IllegalStateException());

        new DossierExpiryScheduler(legacy, governance, service).scanAllExpiredExceptions();

        for (var id : List.of("A", "B", "C")) {
            verify(service).checkAndMarkExpiredExceptions(id, null);
        }
        verifyNoMoreInteractions(service);
    }
}

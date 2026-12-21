package com.example.retail_loan_document_completeness_checker.security;

import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.DossierVersion;
import com.example.retail_loan_document_completeness_checker.repositories.DossierVersionRepository;
import com.example.retail_loan_document_completeness_checker.services.DossierPersistenceService;
import com.example.retail_loan_document_completeness_checker.services.DossierService;
import org.springframework.data.domain.Pageable;

import java.util.Arrays;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public final class Cat03ListFixture {
    private Cat03ListFixture() {}

    // Simulate an over-inclusive database result. Exercise the real lender/owner
    // filters, and fail the positive assertion if the query loses its scope.
    public static DossierService service(String lender, String owner, Application... rows) {
        var versions = mock(DossierVersionRepository.class);
        var records = Arrays.stream(rows).map(app -> {
            var version = new DossierVersion();
            version.setApplication(app);
            version.setVersionNumber(1);
            return version;
        }).toList();
        when(versions.findLatestVisible(lender, owner, null, Pageable.unpaged())).thenReturn(records);
        return new DossierService(null, new DossierPersistenceService(null, versions, null), null);
    }
}

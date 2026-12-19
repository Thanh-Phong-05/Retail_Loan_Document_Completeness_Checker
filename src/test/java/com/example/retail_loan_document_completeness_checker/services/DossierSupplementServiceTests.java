package com.example.retail_loan_document_completeness_checker.services;

import com.example.retail_loan_document_completeness_checker.dto.RequestSupplementRequest;
import com.example.retail_loan_document_completeness_checker.dto.RequestSupplementResponse;
import com.example.retail_loan_document_completeness_checker.dto.SupplementRequestHistoryItem;
import com.example.retail_loan_document_completeness_checker.exceptions.SupplementRequestException;
import com.example.retail_loan_document_completeness_checker.models.Application;
import com.example.retail_loan_document_completeness_checker.models.AuditLog;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class DossierSupplementServiceTests {

    @Mock
    private ApplicationRepository applicationRepository;

    @Mock
    private AuditLogRepository auditLogRepository;

    private DossierSupplementService service;

    @BeforeEach
    void setUp() {
        service = new DossierSupplementService(applicationRepository, auditLogRepository);
    }

    @Test
    void requestSupplementUpdatesStatusToIncompleteAndWritesAuditLog() {
        Application application = new Application();
        application.setApplicationId("APP-SUPP-01");
        application.setLenderId("LENDER_DEFAULT");
        application.setCompletenessStatus(CompletenessStatus.REVIEW_NEEDED);

        given(applicationRepository.findByIdForUpdate("APP-SUPP-01")).willReturn(Optional.of(application));
        given(applicationRepository.save(any(Application.class))).willAnswer(invocation -> invocation.getArgument(0));
        given(auditLogRepository.save(any(AuditLog.class))).willAnswer(invocation -> invocation.getArgument(0));

        var request = new RequestSupplementRequest(
                "Thieu sao ke luong 3 thang gan nhat",
                "Le Trong Phuc",
                List.of("INCOME_PROOF")
        );

        RequestSupplementResponse response = service.requestSupplement("APP-SUPP-01", request, reviewerAuth());

        assertThat(response.applicationId()).isEqualTo("APP-SUPP-01");
        assertThat(response.previousStatus()).isEqualTo(CompletenessStatus.REVIEW_NEEDED);
        assertThat(response.completenessStatus()).isEqualTo(CompletenessStatus.INCOMPLETE);
        assertThat(response.reason()).isEqualTo("Thieu sao ke luong 3 thang gan nhat");
        assertThat(response.requestedBy()).isEqualTo("reviewer");
        assertThat(response.auditLogId()).isNotBlank();
        assertThat(application.getCompletenessStatus()).isEqualTo(CompletenessStatus.INCOMPLETE);

        ArgumentCaptor<AuditLog> logCaptor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(logCaptor.capture());
        AuditLog savedLog = logCaptor.getValue();
        assertThat(savedLog.getAction()).isEqualTo("SUPPLEMENT_REQUESTED");
        assertThat(savedLog.getDetails()).contains("Thieu sao ke luong 3 thang gan nhat");
        assertThat(savedLog.getDetails()).contains("reviewer");
        assertThat(savedLog.getDetails()).contains("INCOME_PROOF");
    }

    @Test
    void requestSupplementThrowsNotFoundWhenApplicationDoesNotExist() {
        given(applicationRepository.findByIdForUpdate("APP-MISSING")).willReturn(Optional.empty());

        var request = new RequestSupplementRequest("Bo sung CCCD", "Le Trong Phuc", List.of());

        assertThatThrownBy(() -> service.requestSupplement("APP-MISSING", request, reviewerAuth()))
                .isInstanceOf(SupplementRequestException.class)
                .satisfies(ex -> {
                    SupplementRequestException sre = (SupplementRequestException) ex;
                    assertThat(sre.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(sre.getCode()).isEqualTo("DOSSIER_NOT_FOUND");
                });
    }

    @Test
    void requestSupplementThrowsConflictWhenDossierAlreadyConfirmed() {
        Application application = new Application();
        application.setApplicationId("APP-CONFIRMED");
        application.setLenderId("LENDER_DEFAULT");
        application.setCompletenessStatus(CompletenessStatus.READY_FOR_CREDIT_REVIEW);

        given(applicationRepository.findByIdForUpdate("APP-CONFIRMED")).willReturn(Optional.of(application));

        var request = new RequestSupplementRequest("Bo sung giay to", "Le Trong Phuc", List.of());

        assertThatThrownBy(() -> service.requestSupplement("APP-CONFIRMED", request, reviewerAuth()))
                .isInstanceOf(SupplementRequestException.class)
                .satisfies(ex -> {
                    SupplementRequestException sre = (SupplementRequestException) ex;
                    assertThat(sre.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(sre.getCode()).isEqualTo("DOSSIER_ALREADY_CONFIRMED");
                });
    }

    @Test
    void getSupplementHistoryReturnsSavedReasons() {
        Application application = new Application();
        application.setApplicationId("APP-SUPP-01");

        AuditLog log = new AuditLog();
        log.setAuditLogId("LOG-01");
        log.setApplication(application);
        log.setAction("SUPPLEMENT_REQUESTED");
        log.setDetails("reason=Anh CCCD bi mo | requestedBy=Le Trong Phuc | previousStatus=REVIEW_NEEDED | newStatus=INCOMPLETE");
        log.setCreatedAt(Instant.parse("2026-12-03T16:30:00Z"));

        given(applicationRepository.existsById("APP-SUPP-01")).willReturn(true);
        given(auditLogRepository.findAll()).willReturn(List.of(log));

        List<SupplementRequestHistoryItem> history = service.getSupplementHistory("APP-SUPP-01");

        assertThat(history).hasSize(1);
        assertThat(history.get(0).reason()).isEqualTo("Anh CCCD bi mo");
        assertThat(history.get(0).requestedBy()).isEqualTo("Le Trong Phuc");
    }

    private Authentication reviewerAuth() {
        return new UsernamePasswordAuthenticationToken(
                "reviewer",
                null,
                List.of(
                        new SimpleGrantedAuthority("ROLE_REVIEWER"),
                        new SimpleGrantedAuthority("LENDER_DEFAULT")
                )
        );
    }
}
package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.dto.RequestSupplementResponse;
import com.example.retail_loan_document_completeness_checker.dto.SupplementRequestHistoryItem;
import com.example.retail_loan_document_completeness_checker.exceptions.SupplementRequestException;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.services.DossierSupplementService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class DossierSupplementControllerTests {

    @Mock
    private DossierSupplementService dossierSupplementService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        var controller = new DossierSupplementController(dossierSupplementService);
        var exceptionHandler = new DossierSupplementExceptionHandler();
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(exceptionHandler, new ApiExceptionHandler())
                .build();
    }

    @Test
    void postRequestSupplementReturns200WhenValid() throws Exception {
        var response = new RequestSupplementResponse(
                "APP-SUPP-01",
                CompletenessStatus.REVIEW_NEEDED,
                CompletenessStatus.INCOMPLETE,
                "Thieu sao ke luong 3 thang gan nhat",
                List.of("INCOME_PROOF"),
                "Le Trong Phuc",
                "audit-uuid-01",
                Instant.parse("2026-12-03T16:30:00Z"),
                "Supplement request recorded and dossier status updated to INCOMPLETE"
        );

        given(dossierSupplementService.requestSupplement(eq("APP-SUPP-01"), any(), any()))
                .willReturn(response);

        mockMvc.perform(post("/api/v1/dossiers/APP-SUPP-01/request-supplement")
                        .principal(reviewerAuth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reason": "Thieu sao ke luong 3 thang gan nhat",
                                  "requestedBy": "Le Trong Phuc",
                                  "missingDocuments": ["INCOME_PROOF"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applicationId").value("APP-SUPP-01"))
                .andExpect(jsonPath("$.completenessStatus").value("INCOMPLETE"))
                .andExpect(jsonPath("$.reason").value("Thieu sao ke luong 3 thang gan nhat"))
                .andExpect(jsonPath("$.auditLogId").value("audit-uuid-01"));
    }

    @Test
    void postRequestSupplementReturns400WhenReasonIsBlank() throws Exception {
        mockMvc.perform(post("/api/v1/dossiers/APP-SUPP-01/request-supplement")
                        .principal(reviewerAuth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reason": "   ",
                                  "requestedBy": "Le Trong Phuc"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SUPPLEMENT_REQUEST"));
    }

    @Test
    void postRequestSupplementReturns404WhenDossierNotFound() throws Exception {
        given(dossierSupplementService.requestSupplement(eq("APP-404"), any(), any()))
                .willThrow(new SupplementRequestException(
                        HttpStatus.NOT_FOUND, "DOSSIER_NOT_FOUND", "Dossier not found"));

        mockMvc.perform(post("/api/v1/dossiers/APP-404/request-supplement")
                        .principal(reviewerAuth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reason": "Bo sung ho so",
                                  "requestedBy": "Le Trong Phuc"
                                }
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DOSSIER_NOT_FOUND"));
    }

    @Test
    void getSupplementHistoryReturns200WithRecordedReasons() throws Exception {
        var item = new SupplementRequestHistoryItem(
                "audit-uuid-01",
                "APP-SUPP-01",
                "SUPPLEMENT_REQUESTED",
                "Thieu sao ke luong 3 thang gan nhat",
                "Le Trong Phuc",
                "reason=Thieu sao ke luong 3 thang gan nhat | requestedBy=Le Trong Phuc",
                Instant.parse("2026-12-03T16:30:00Z")
        );

        given(dossierSupplementService.getSupplementHistory("APP-SUPP-01"))
                .willReturn(List.of(item));

        mockMvc.perform(get("/api/v1/dossiers/APP-SUPP-01/supplement-requests")
                        .principal(reviewerAuth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].auditLogId").value("audit-uuid-01"))
                .andExpect(jsonPath("$[0].reason").value("Thieu sao ke luong 3 thang gan nhat"));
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
package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.dto.DecisionHistoryItem;
import com.example.retail_loan_document_completeness_checker.dto.StaleStatusResponse;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DecisionType;
import com.example.retail_loan_document_completeness_checker.models.StaleReasonCode;
import com.example.retail_loan_document_completeness_checker.security.ConfirmAuthorizationService;
import com.example.retail_loan_document_completeness_checker.security.ConfirmSecurityConfig;
import com.example.retail_loan_document_completeness_checker.security.DossierFileAuthorizationService;
import com.example.retail_loan_document_completeness_checker.services.DossierStaleService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(value = DossierStaleController.class, properties = "debug=false")
@Import({ConfirmSecurityConfig.class, ConfirmAuthorizationService.class, DossierFileAuthorizationService.class})
class DossierStaleControllerTests {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    DossierStaleService staleService;

    @Test
    void invalidateEndpointReturnsStaleResponse() throws Exception {
        Instant now = Instant.parse("2026-12-15T03:30:00Z");
        var historyItem = new DecisionHistoryItem(
                "dec-1", "APP-2026-007", "LENDER_HCM_01", 2, DecisionType.MARKED_STALE, CompletenessStatus.STALE,
                "system", "system", StaleReasonCode.FILE_ADDED_OR_REPLACED,
                StaleReasonCode.FILE_ADDED_OR_REPLACED.getDisplayLabel(),
                List.of("LABOR_CONTRACT"), "Thay thế Hợp đồng lao động mới", "dec-0900", now, true
        );
        var response = new StaleStatusResponse(
                "APP-2026-007", 2, CompletenessStatus.READY_FOR_CREDIT_REVIEW, CompletenessStatus.STALE,
                StaleReasonCode.FILE_ADDED_OR_REPLACED,
                StaleReasonCode.FILE_ADDED_OR_REPLACED.getDisplayLabel(),
                "Thay thế Hợp đồng lao động mới", now, List.of("LABOR_CONTRACT"),
                true, true, false, "audit-1", List.of(historyItem)
        );
        given(staleService.markStale(eq("APP-2026-007"), any(), any())).willReturn(response);

        mockMvc.perform(post("/api/v1/dossiers/APP-2026-007/invalidate")
                        .with(officer())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "staleReasonCode": "FILE_ADDED_OR_REPLACED",
                                  "reasonDetail": "Thay thế Hợp đồng lao động mới",
                                  "affectedDocumentTypes": ["LABOR_CONTRACT"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentStatus").value("STALE"))
                .andExpect(jsonPath("$.staleReasonCode").value("FILE_ADDED_OR_REPLACED"))
                .andExpect(jsonPath("$.handoffExportLocked").value(true))
                .andExpect(jsonPath("$.decisionHistory[0].readOnly").value(true));
    }

    @Test
    void reopenReviewEndpointReturnsReviewNeededResponse() throws Exception {
        Instant now = Instant.parse("2026-12-15T03:35:00Z");
        var response = new StaleStatusResponse(
                "APP-2026-007", 2, CompletenessStatus.STALE, CompletenessStatus.REVIEW_NEEDED,
                StaleReasonCode.FILE_ADDED_OR_REPLACED,
                StaleReasonCode.FILE_ADDED_OR_REPLACED.getDisplayLabel(),
                "Thay thế Hợp đồng lao động mới", now, List.of("LABOR_CONTRACT"),
                false, false, false, "audit-2", List.of()
        );
        given(staleService.reopenReview(eq("APP-2026-007"), any(), any())).willReturn(response);

        mockMvc.perform(post("/api/v1/dossiers/APP-2026-007/reopen-review")
                        .with(officer())
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "affectedSectionConfirmed": true,
                                  "reviewerName": "Đặng Khánh Hợp",
                                  "note": "Đã rà soát lại Hợp đồng lao động mới",
                                  "verifiedDocumentTypes": ["LABOR_CONTRACT"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.previousStatus").value("STALE"))
                .andExpect(jsonPath("$.currentStatus").value("REVIEW_NEEDED"))
                .andExpect(jsonPath("$.handoffExportLocked").value(false));
    }

    @Test
    void decisionHistoryEndpointReturnsReadOnlyList() throws Exception {
        Instant readyAt = Instant.parse("2026-12-15T02:00:00Z");
        given(staleService.getDecisionHistory(eq("APP-2026-007"), eq("LENDER_HCM_01"), any())).willReturn(List.of(
                new DecisionHistoryItem(
                        "dec-0900", "APP-2026-007", "LENDER_HCM_01", 1,
                        DecisionType.SNAPSHOT_VERIFIED, CompletenessStatus.READY_FOR_CREDIT_REVIEW,
                        "officer", "Đặng Khánh Hợp", null, null, List.of(),
                        "Chốt đạt chuẩn lúc 09:00", null, readyAt, true
                )
        ));

        mockMvc.perform(get("/api/v1/dossiers/APP-2026-007/decision-history")
                        .with(officer())
                        .param("lenderId", "LENDER_HCM_01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].lenderId").value("LENDER_HCM_01"))
                .andExpect(jsonPath("$[0].decisionType").value("SNAPSHOT_VERIFIED"))
                .andExpect(jsonPath("$[0].decisionStatus").value("READY_FOR_CREDIT_REVIEW"))
                .andExpect(jsonPath("$[0].readOnly").value(true));
    }

    private RequestPostProcessor officer() {
        return user("officer").authorities(
                new SimpleGrantedAuthority("ROLE_OFFICER"),
                new SimpleGrantedAuthority("LENDER_HCM_01")
        );
    }
}
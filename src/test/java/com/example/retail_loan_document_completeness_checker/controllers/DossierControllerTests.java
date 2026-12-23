
package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.dto.DocumentResponse;
import com.example.retail_loan_document_completeness_checker.dto.DossierResponse;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.models.CompletenessStatus;
import com.example.retail_loan_document_completeness_checker.models.DocStatus;
import com.example.retail_loan_document_completeness_checker.models.DocType;
import com.example.retail_loan_document_completeness_checker.security.ConfirmAuthorizationService;
import com.example.retail_loan_document_completeness_checker.security.ConfirmSecurityConfig;
import com.example.retail_loan_document_completeness_checker.security.DossierFileAuthorizationService;
import com.example.retail_loan_document_completeness_checker.services.DossierService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(value = DossierController.class, properties = "debug=false")
@Import({ConfirmSecurityConfig.class, ConfirmAuthorizationService.class})
class DossierControllerTests {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    DossierService dossierService;

    @MockitoBean
    DossierFileAuthorizationService fileAuthorization;

    @Test
    void uploadsDossierAndReturnsCreatedResponse() throws Exception {
        given(dossierService.upload(any(), anyList())).willReturn(dossierResponse());

        var metadata = new MockMultipartFile(
                "metadata",
                "",
                MediaType.APPLICATION_JSON_VALUE,
                """
                        {
                          "applicationId": "APP-001",
                          "productType": "UNSECURED_SALARIED_LOAN",
                          "applicantName": "Dao Quoc Thanh"
                        }
                        """.getBytes()
        );

        var document = new MockMultipartFile(
                "files",
                "statement.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                "%PDF-1.4\nexample".getBytes()
        );

        mockMvc.perform(multipart("/api/v1/dossiers/upload")
                        .file(metadata)
                        .file(document)
                        .with(reviewer()))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/v1/dossiers/APP-001"))
                .andExpect(jsonPath("$.applicationId").value("APP-001"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.completenessStatus").value("INCOMPLETE"))
                .andExpect(jsonPath("$.documents[0].fileHashSha256").value("abc123"))
                .andExpect(jsonPath("$.documents[0].reason").value(nullValue()));
    }

    @Test
    void returnsLatestDossier() throws Exception {
        given(dossierService.getLatest("APP-001")).willReturn(dossierResponse());

        mockMvc.perform(get("/api/v1/dossiers/APP-001").with(reviewer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completenessStatus").value("INCOMPLETE"))
                .andExpect(jsonPath("$.documents[0].status").value("PENDING"))
                .andExpect(jsonPath("$.documents[0].reason").value(nullValue()));
    }

    @Test
    void returnsProblemDetailWhenDossierDoesNotExist() throws Exception {
        given(dossierService.getLatest("APP-404"))
                .willThrow(new DossierNotFoundException("APP-404"));

        mockMvc.perform(get("/api/v1/dossiers/APP-404").with(reviewer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DOSSIER_NOT_FOUND"));
    }

    @Test
    void returnsAllDossiersWhenApplicantNameIsNotProvided() throws Exception {
        given(dossierService.getAllDossiers(
                isNull(),
                any(),
                eq(org.springframework.data.domain.Pageable.unpaged())
        )).willReturn(List.of(dossierResponse()));

        mockMvc.perform(get("/api/v1/dossiers").with(reviewer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].applicationId").value("APP-001"))
                .andExpect(jsonPath("$[0].applicantName").value("Dao Quoc Thanh"))
                .andExpect(jsonPath("$[0].version").value(1));
    }

    @Test
    void filtersDossiersByApplicantName() throws Exception {
        given(dossierService.getAllDossiers(
                eq("Thanh"),
                any(),
                eq(org.springframework.data.domain.Pageable.unpaged())
        )).willReturn(List.of(dossierResponse()));

        mockMvc.perform(get("/api/v1/dossiers")
                        .with(reviewer())
                        .param("applicantName", "Thanh"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].applicantName").value("Dao Quoc Thanh"));
    }

    @Test
    void returnsEmptyListWhenNoDossiersMatch() throws Exception {
        given(dossierService.getAllDossiers(
                eq("Unknown"),
                any(),
                eq(org.springframework.data.domain.Pageable.unpaged())
        )).willReturn(List.of());

        mockMvc.perform(get("/api/v1/dossiers")
                        .with(reviewer())
                        .param("applicantName", "Unknown"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    private RequestPostProcessor reviewer() {
        return user("reviewer").authorities(
                new SimpleGrantedAuthority("ROLE_REVIEWER"),
                new SimpleGrantedAuthority("LENDER_DEFAULT")
        );
    }

    private DossierResponse dossierResponse() {
        var document = new DocumentResponse(
                "FILE-001",
                DocType.UNKNOWN,
                "statement.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                16,
                "abc123",
                DocStatus.PENDING,
                null,
                null,
                0,
                0
        );

        return new DossierResponse(
                "APP-001",
                "UNSECURED_SALARIED_LOAN",
                "Dao Quoc Thanh",
                LocalDate.of(2026, 11, 11),
                1,
                Instant.parse("2026-11-11T10:00:00Z"),
                CompletenessStatus.INCOMPLETE,
                List.of(document)
        );
    }
}

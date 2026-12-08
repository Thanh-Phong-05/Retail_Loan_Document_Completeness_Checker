package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.dto.DocumentContent;
import com.example.retail_loan_document_completeness_checker.exceptions.DossierNotFoundException;
import com.example.retail_loan_document_completeness_checker.security.ConfirmSecurityConfig;
import com.example.retail_loan_document_completeness_checker.security.DossierFileAuthorizationService;
import com.example.retail_loan_document_completeness_checker.security.DossierFileScope;
import com.example.retail_loan_document_completeness_checker.services.DossierService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(value = DossierController.class, properties = "debug=false")
@Import({ConfirmSecurityConfig.class, DossierFileAuthorizationService.class, ApiExceptionHandler.class})
class DossierFileHttpTests {
    private static final String FILE = "/api/v1/dossiers/APP-001/files/FILE-001";

    @Autowired MockMvc mvc;
    @MockitoBean DossierService dossierService;
    @MockitoBean DossierFileScope fileScope;

    @Test
    void anonymousAndForgedHeadersCannotReadFile() throws Exception {
        mvc.perform(get(FILE).header("X-User", "officer").header("X-Role", "OFFICER"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("FILE_AUTHENTICATION_REQUIRED"));
        verifyNoInteractions(dossierService);
    }

    @Test
    void roleWithoutCaseScopeCannotReadFile() throws Exception {
        mvc.perform(get(FILE).with(user("officer").roles("OFFICER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FILE_ACCESS_DENIED"));
        verifyNoInteractions(dossierService);
    }

    @Test
    void reviewerCannotReadEvenWhenAnExternalScopeGrantsAccess() throws Exception {
        when(fileScope.mayRead(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq("APP-001")))
                .thenReturn(true);
        mvc.perform(get(FILE).with(user("reviewer").roles("REVIEWER")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(dossierService);
    }

    @Test
    void customerWithVerifiedScopeReceivesInlinePdfOnBothRoutes() throws Exception {
        byte[] bytes = "%PDF-1.4\nsynthetic".getBytes();
        when(fileScope.mayRead(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq("APP-001")))
                .thenReturn(true);
        when(dossierService.getFileContent("APP-001", "FILE-001"))
                .thenReturn(new DocumentContent(new ByteArrayResource(bytes), "statement.pdf", "application/pdf"));

        for (String route : new String[]{FILE, FILE + "/content"}) {
            mvc.perform(get(route).with(user("customer").roles("CUSTOMER")))
                    .andExpect(status().isOk())
                    .andExpect(content().bytes(bytes))
                    .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/pdf"))
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                    .andExpect(header().string("X-Frame-Options", "DENY"))
                    .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                            org.hamcrest.Matchers.startsWith("inline")));
        }
    }

    @Test
    void scopedCallerGetsCorrectImageTypes() throws Exception {
        when(fileScope.mayRead(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq("APP-001")))
                .thenReturn(true);
        for (String type : new String[]{"image/png", "image/jpeg"}) {
            when(dossierService.getFileContent("APP-001", "FILE-001"))
                    .thenReturn(new DocumentContent(new ByteArrayResource(new byte[]{1, 2, 3}), "photo", type));
            mvc.perform(get(FILE).with(user("officer").roles("OFFICER")))
                    .andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.CONTENT_TYPE, type));
        }
    }

    @Test
    void fileFromAnotherDossierReturnsNotFoundToScopedCaller() throws Exception {
        when(fileScope.mayRead(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq("APP-001")))
                .thenReturn(true);
        when(dossierService.getFileContent("APP-001", "FILE-001"))
                .thenThrow(new DossierNotFoundException("APP-001"));
        mvc.perform(get(FILE).with(user("officer").roles("OFFICER")))
                .andExpect(status().isNotFound());
    }
}

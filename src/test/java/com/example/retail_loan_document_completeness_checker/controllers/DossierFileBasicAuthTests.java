package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.dto.DocumentContent;
import com.example.retail_loan_document_completeness_checker.security.ConfirmSecurityConfig;
import com.example.retail_loan_document_completeness_checker.security.DossierFileAuthorizationService;
import com.example.retail_loan_document_completeness_checker.security.DossierFileScope;
import com.example.retail_loan_document_completeness_checker.services.DossierService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real group Basic filter/accounts; dossier service and case grants are test doubles. */
@WebMvcTest(value = DossierController.class, properties = "debug=false")
@Import({ConfirmSecurityConfig.class, DossierFileAuthorizationService.class, ApiExceptionHandler.class})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("file-basic-check")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DossierFileBasicAuthTests {
    private static final String FILE = "/api/v1/dossiers/FIXTURE-001/files/FIXTURE-PDF";
    @Autowired MockMvc mvc;
    @org.springframework.test.context.bean.override.convention.TestBean(methodName = "fixtureUsers")
    UserDetailsService confirmUserDetailsService;
    @MockitoBean DossierService dossiers;
    @MockitoBean DossierFileScope scope;
    private static final String FIXTURE_PASSWORD = java.util.UUID.randomUUID().toString();

    static UserDetailsService fixtureUsers() {
        var encoder = org.springframework.security.crypto.factory.PasswordEncoderFactories
                .createDelegatingPasswordEncoder();
        var manager = new org.springframework.security.provisioning.InMemoryUserDetailsManager();
        for (String name : new String[]{"officer", "reviewer"}) {
            manager.createUser(org.springframework.security.core.userdetails.User.withUsername(name)
                    .password(encoder.encode(FIXTURE_PASSWORD))
                    .authorities("ROLE_" + name.toUpperCase(java.util.Locale.ROOT), "LENDER_DEFAULT").build());
        }
        return manager;
    }

    @Test
    void anonymousAndForgedRoleHeadersRemainUnauthorized() throws Exception {
        mvc.perform(get(FILE).header("X-User", "officer").header("X-Role", "OFFICER"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
        verifyNoInteractions(dossiers, scope);
    }

    @Test
    void incorrectBasicPasswordFailsBeforeFileLookup() throws Exception {
        mvc.perform(get(FILE).with(httpBasic("officer", "intentionally-invalid-fixture")))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(dossiers, scope);
    }

    @Test
    void filePreflightAcceptsAuthorizationFromTheConfiguredFrontend() throws Exception {
        mvc.perform(options(FILE + "/content")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
                .andExpect(header().string("Access-Control-Allow-Headers", "authorization"));
        verifyNoInteractions(dossiers, scope);
    }

    @Test
    void mockedScopeCanDenyAuthenticatedAccounts() throws Exception {
        for (String username : new String[]{"officer", "reviewer"}) {
            mvc.perform(get(FILE).with(httpBasic(username, FIXTURE_PASSWORD)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FILE_ACCESS_DENIED"));
        }
        verifyNoInteractions(dossiers);
    }

    @Test
    void testOnlyGrantAllowsBothFileRoutesWithRealBasicAuthentication() throws Exception {
        when(scope.mayRead(any(), eq("FIXTURE-001"))).thenAnswer(invocation ->
                "officer".equals(((org.springframework.security.core.Authentication) invocation.getArgument(0)).getName()));
        byte[] bytes = "%PDF-1.4\nfixture".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        when(dossiers.getFileContent("FIXTURE-001", "FIXTURE-PDF"))
                .thenReturn(new DocumentContent(new ByteArrayResource(bytes), "fixture.pdf", "application/pdf"));
        for (String route : new String[]{FILE, FILE + "/content"}) {
            mvc.perform(get(route).with(httpBasic("officer", FIXTURE_PASSWORD)))
                    .andExpect(status().isOk()).andExpect(content().bytes(bytes))
                    .andExpect(content().contentType("application/pdf"))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("inline")));
        }
        // The grant names only one case; a different application must remain forbidden.
        mvc.perform(get(FILE.replace("FIXTURE-001", "FIXTURE-OTHER"))
                        .with(httpBasic("officer", FIXTURE_PASSWORD)))
                .andExpect(status().isForbidden());
    }
}

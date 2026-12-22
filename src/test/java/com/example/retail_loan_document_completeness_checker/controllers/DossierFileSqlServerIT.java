package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.services.DocumentScanner;

import com.example.retail_loan_document_completeness_checker.TestDocuments;
import com.example.retail_loan_document_completeness_checker.models.DocumentFile;
import com.example.retail_loan_document_completeness_checker.repositories.DocumentFileRepository;
import com.example.retail_loan_document_completeness_checker.security.DossierFileScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariables;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Opt-in only: a new disposable database on a fixed loopback port. */
@EnabledIfEnvironmentVariables({
        @EnabledIfEnvironmentVariable(named = "UNIT02_87_SQLSERVER_IT_ENABLED", matches = "true"),
        @EnabledIfEnvironmentVariable(named = "UNIT02_87_SQLSERVER_IT_URL", matches =
                "jdbc:sqlserver://127\\.0\\.0\\.1:11434;databaseName=RetailLoanFile87_IT;encrypt=false")
})
@SpringBootTest(properties = "debug=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DossierFileSqlServerIT {
    @org.springframework.test.context.bean.override.convention.TestBean(methodName = "cleanTestScanner")
    DocumentScanner scanner;

    static DocumentScanner cleanTestScanner() {
        return path -> DocumentScanner.Verdict.CLEAN;
    }

    private static final String APPLICATION_ID = "APP-UNIT02-87-IT";
    private static final Path STORAGE = Path.of("target", "unit02-87-file-it-" + UUID.randomUUID())
            .toAbsolutePath().normalize();

    @DynamicPropertySource
    static void isolatedSqlServer(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("UNIT02_87_SQLSERVER_IT_URL"));
        registry.add("spring.datasource.username", () -> System.getenv("UNIT02_87_SQLSERVER_IT_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("UNIT02_87_SQLSERVER_IT_PASSWORD"));
        registry.add("spring.datasource.driver-class-name", () -> "com.microsoft.sqlserver.jdbc.SQLServerDriver");
        // validate preserves a schema provisioned using the reviewed SQL outside this test.
        String schemaMode = System.getenv("UNIT02_87_SQLSERVER_SCHEMA_MODE");
        if (schemaMode != null && !schemaMode.equals("validate")) {
            throw new IllegalArgumentException("Explicit schema mode must be validate");
        }
        registry.add("spring.jpa.hibernate.ddl-auto", () -> schemaMode == null ? "create-drop" : schemaMode);
        registry.add("app.storage.location", STORAGE::toString);
        registry.add("app.camunda.enabled", () -> "false");
    }

    @Autowired MockMvc mvc;
    @Autowired DocumentFileRepository files;
    @MockitoBean DossierFileScope scope;

    @Test
    void uploadsThreeFormatsAndReadsOriginalBytesFromSqlMetadataAndDisk() throws Exception {
        byte[] pdf = TestDocuments.pdf(1);
        byte[] png = TestDocuments.image("png");
        byte[] jpeg = TestDocuments.image("jpg");
        Map<String, byte[]> expected = Map.of("sample.pdf", pdf, "sample.png", png, "sample.jpg", jpeg);
        Map<String, String> types = Map.of("sample.pdf", MediaType.APPLICATION_PDF_VALUE,
                "sample.png", MediaType.IMAGE_PNG_VALUE, "sample.jpg", MediaType.IMAGE_JPEG_VALUE);
        var metadata = new MockMultipartFile("metadata", "", MediaType.APPLICATION_JSON_VALUE,
                ("{\"applicationId\":\"" + APPLICATION_ID
                        + "\",\"productType\":\"LOAN\",\"applicantName\":\"Synthetic Applicant\"}")
                        .getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart("/api/v1/dossiers/upload").file(metadata)
                        .file(new MockMultipartFile("files", "sample.pdf", types.get("sample.pdf"), pdf)))
                .andExpect(status().isUnauthorized());
        assertThat(files.count()).isZero();

        mvc.perform(multipart("/api/v1/dossiers/upload").file(metadata)
                        .file(new MockMultipartFile("files", "sample.pdf", types.get("sample.pdf"), pdf))
                        .file(new MockMultipartFile("files", "sample.png", types.get("sample.png"), png))
                        .file(new MockMultipartFile("files", "sample.jpg", types.get("sample.jpg"), jpeg))
                        .with(user("officer").roles("OFFICER")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.documents.length()").value(3));

        assertThat(files.count()).isEqualTo(3);
        when(scope.mayRead(any(), eq(APPLICATION_ID))).thenReturn(true);
        for (DocumentFile file : files.findAll()) {
            byte[] bytes = expected.get(file.getFileName());
            assertThat(bytes).isNotNull();
            assertThat(Files.readAllBytes(STORAGE.resolve(file.getStoredFileName()))).isEqualTo(bytes);
            assertThat(file.getFileHashSha256()).isEqualTo(HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(bytes)));
            mvc.perform(get("/api/v1/dossiers/{applicationId}/files/{fileId}",
                            APPLICATION_ID, file.getFileId()).with(user("officer").roles("OFFICER")))
                    .andExpect(status().isOk())
                    .andExpect(content().bytes(bytes))
                    .andExpect(header().string(HttpHeaders.CONTENT_TYPE, types.get(file.getFileName())))
                    .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                            org.hamcrest.Matchers.startsWith("inline")));
        }

        String oneFileId = files.findAll().get(0).getFileId();
        when(scope.mayRead(any(), eq("APP-OTHER"))).thenReturn(true);
        mvc.perform(get("/api/v1/dossiers/APP-OTHER/files/{fileId}", oneFileId)
                        .with(user("officer").roles("OFFICER")))
                .andExpect(status().isNotFound());
    }

    @AfterAll
    static void removeOnlyTestFiles() throws Exception {
        if (!Files.isDirectory(STORAGE)) return;
        java.util.List<Path> testFiles;
        try (Stream<Path> paths = Files.list(STORAGE)) {
            testFiles = paths.toList();
        }
        for (Path file : testFiles) deleteTestPath(file);
        deleteTestPath(STORAGE);
    }

    private static void deleteTestPath(Path path) throws Exception {
        if (!path.toAbsolutePath().normalize().startsWith(STORAGE)) {
            throw new IllegalArgumentException("Cleanup must stay inside this test's storage");
        }
        // Windows can briefly retain a handle after the viewer/resource stream closes.
        for (int attempt = 0; ; attempt++) {
            try {
                Files.deleteIfExists(path);
                return;
            } catch (java.nio.file.FileSystemException locked) {
                if (attempt == 4) throw locked;
                Thread.sleep(100L * (attempt + 1));
            }
        }
    }
}

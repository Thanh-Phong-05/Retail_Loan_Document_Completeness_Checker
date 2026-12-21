package com.example.retail_loan_document_completeness_checker.controllers;

import com.example.retail_loan_document_completeness_checker.services.DocumentScanner;

import com.example.retail_loan_document_completeness_checker.TestDocuments;
import com.example.retail_loan_document_completeness_checker.repositories.ApplicationRepository;
import com.example.retail_loan_document_completeness_checker.repositories.DocumentFileRepository;
import com.example.retail_loan_document_completeness_checker.repositories.AuditLogRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Real HTTP, existing Basic filter, real repositories/storage and production PO scope.
 * Only the identity directory is replaced with generated test users. Camunda is disabled. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "debug=false",
        "spring.autoconfigure.exclude=io.camunda.zeebe.spring.client.CamundaAutoConfiguration",
        "zeebe.client.enabled=false", "camunda.client.zeebe.enabled=false"})
@ActiveProfiles("file-po-integration")
class DossierFileOwnershipTests {
    @org.springframework.test.context.bean.override.convention.TestBean(methodName = "cleanTestScanner")
    DocumentScanner scanner;

    static DocumentScanner cleanTestScanner() {
        return path -> DocumentScanner.Verdict.CLEAN;
    }

    static final String PASSWORD = UUID.randomUUID().toString();
    static final Path STORAGE = Path.of("target", "ownership-" + UUID.randomUUID()).toAbsolutePath();
    static final HttpClient HTTP = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    static final String APP = "PO-" + UUID.randomUUID().toString().substring(0, 8);
    static final byte[][] BYTES = {
            TestDocuments.pdf(1), TestDocuments.image("png"), TestDocuments.image("jpg")};
    static final String[] TYPES = {"application/pdf", "image/png", "image/jpeg"};
    static final String[] NAMES = {"sample.pdf", "sample.png", "sample.jpg"};

    @TestBean(methodName = "testUsers") UserDetailsService confirmUserDetailsService;
    // File API tests do not execute the unrelated Zeebe/OCR worker.
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    com.example.retail_loan_document_completeness_checker.workers.OcrCheckWorker ocrWorker;
    static UserDetailsService testUsers() {
        var entries = java.util.List.of(
                User.withUsername("customer-A").password("{noop}" + PASSWORD).roles("CUSTOMER").build(),
                User.withUsername("customer-B").password("{noop}" + PASSWORD).roles("CUSTOMER").build(),
                User.withUsername("Customer-A").password("{noop}" + PASSWORD).roles("CUSTOMER").build(),
                User.withUsername("staff").password("{noop}" + PASSWORD).roles("OFFICER").build(),
                User.withUsername("review-only").password("{noop}" + PASSWORD).roles("REVIEWER").build());
        var directory = entries.stream().collect(java.util.stream.Collectors.toMap(
                org.springframework.security.core.userdetails.UserDetails::getUsername, value -> value));
        return username -> {
            var found = directory.get(username);
            if (found == null) throw new org.springframework.security.core.userdetails.UsernameNotFoundException("Unknown test identity");
            // Authentication erases credentials from its principal after success.
            // Return a fresh principal so the directory's stored verifier is retained.
            return User.withUserDetails(found).build();
        };
    }

    @DynamicPropertySource
    static void isolatedEnvironment(DynamicPropertyRegistry registry) {
        registry.add("app.storage.location", STORAGE::toString);
        registry.add("app.camunda.enabled", () -> "false");
        registry.add("spring.jpa.show-sql", () -> "false");
        String url = System.getenv("FILE87_PO_SQL_URL");
        if (url != null) {
            if (!url.equals("jdbc:sqlserver://127.0.0.1:1433;databaseName=RetailLoanFile87_PO_IT;encrypt=true;trustServerCertificate=true"))
                throw new IllegalStateException("SQL test must use its isolated local database");
            registry.add("spring.datasource.url", () -> url);
            registry.add("spring.datasource.username", () -> System.getenv("FILE87_PO_SQL_USER"));
            registry.add("spring.datasource.password", () -> System.getenv("FILE87_PO_SQL_PASSWORD"));
            registry.add("spring.datasource.driver-class-name", () -> "com.microsoft.sqlserver.jdbc.SQLServerDriver");
            registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        } else {
            registry.add("spring.datasource.url", () -> "jdbc:h2:mem:file87-po;MODE=MSSQLServer;DB_CLOSE_DELAY=-1");
            registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
        }
    }

    @Autowired ServletWebServerApplicationContext server;
    @Autowired ApplicationRepository applications;
    @Autowired DocumentFileRepository files;
    @Autowired AuditLogRepository audits;
    @Autowired ObjectMapper json;

    URI uri(String path) { return URI.create("http://127.0.0.1:" + server.getWebServer().getPort() + path); }
    HttpRequest.Builder request(String path, String user) {
        var builder = HttpRequest.newBuilder(uri(path));
        if (user != null) builder.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                (user + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8)));
        return builder;
    }
    HttpResponse<byte[]> read(String app, String id, String user, String suffix) throws Exception {
        return HTTP.send(request("/api/v1/dossiers/" + app + "/files/" + id + suffix, user).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
    }
    HttpResponse<byte[]> upload(String app, String user) throws Exception {
        String boundary = "file87-boundary";
        var body = new java.io.ByteArrayOutputStream();
        body.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\"metadata\"\r\nContent-Type: application/json\r\n\r\n"
                +"{\"applicationId\":\""+app+"\",\"productType\":\"LOAN\",\"applicantName\":\"Same Display Name\"}\r\n")
                .getBytes(StandardCharsets.UTF_8));
        for (int i=0;i<3;i++) {
            body.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\"files\"; filename=\""+NAMES[i]
                    +"\"\r\nContent-Type: "+TYPES[i]+"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            body.write(BYTES[i]); body.write("\r\n".getBytes(StandardCharsets.US_ASCII));
        }
        body.write(("--"+boundary+"--\r\n").getBytes(StandardCharsets.US_ASCII));
        return HTTP.send(request("/api/v1/dossiers/upload", user)
                        .header("Content-Type", "multipart/form-data; boundary="+boundary)
                        .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build(),
                HttpResponse.BodyHandlers.ofByteArray());
    }
    long diskFiles() throws Exception {
        try(var stream=Files.list(STORAGE)) { return stream.count(); }
    }

    @Test
    void actualHttpEnforcesPoPolicyAndPersistsTrustedOwnershipAcrossVersions() throws Exception {
        var first = upload(APP, "customer-A");
        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(applications.findById(APP).orElseThrow().getOwnerSubject()).isEqualTo("customer-A");
        var documents = new java.util.ArrayList<com.example.retail_loan_document_completeness_checker.models.DocumentFile>();
        for (var doc : json.readTree(first.body()).get("documents"))
            documents.add(files.findById(doc.get("fileId").asString()).orElseThrow());
        assertThat(documents).hasSize(3);
        for(var file:documents) {
            int index = java.util.List.of(NAMES).indexOf(file.getFileName());
            assertThat(file.getFileHashSha256()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(BYTES[index])));
            for(String suffix:new String[]{"", "/content"}) {
                for(String user:new String[]{"customer-A", "staff", "review-only"}) {
                    var response=read(APP, file.getFileId(), user, suffix);
                    assertThat(response.statusCode()).isEqualTo(200);
                    assertThat(response.body()).isEqualTo(BYTES[index]);
                    assertThat(response.headers().firstValue("Content-Type")).contains(TYPES[index]);
                    assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
                    assertThat(response.headers().firstValue("Content-Disposition").orElseThrow()).startsWith("inline");
                }
                for(String user:new String[]{"customer-B", "Customer-A"})
                    assertThat(read(APP,file.getFileId(),user,suffix).statusCode()).isEqualTo(403);
                assertThat(read(APP,file.getFileId(),null,suffix).statusCode()).isEqualTo(401);
            }
        }
        String id=documents.get(0).getFileId();
        assertThat(read("OTHER-CASE",id,"staff", "").statusCode()).isEqualTo(404);
        assertThat(read(APP,"missing-file","customer-A", "").statusCode()).isEqualTo(404);
        var forged=HTTP.send(request("/api/v1/dossiers/"+APP+"/files/"+id,null)
                .header("X-User","customer-A").header("X-Role","OFFICER").GET().build(),HttpResponse.BodyHandlers.ofByteArray());
        assertThat(forged.statusCode()).isEqualTo(401);
        long beforeDisk=diskFiles(), beforeAudit=audits.count(), beforeFiles=files.count();
        for(String user:new String[]{"customer-B", "staff", "review-only"})
            assertThat(upload(APP,user).statusCode()).isEqualTo(403);
        assertThat(upload(APP,null).statusCode()).isEqualTo(401);
        assertThat(diskFiles()).isEqualTo(beforeDisk);
        assertThat(files.count()).isEqualTo(beforeFiles);
        // Denials are now audited. No successful upload event or untrusted owner change.
        assertThat(audits.count()).isEqualTo(beforeAudit + 1);
        assertThat(audits.findByApplicationApplicationIdOrderByCreatedAtAsc(APP))
                .filteredOn(row -> "DOSSIER_ACCESS_DENIED".equals(row.getAction())).hasSize(1);
        var second=upload(APP,"customer-A");
        assertThat(second.statusCode()).isEqualTo(201);
        assertThat(json.readTree(second.body()).get("version").asInt()).isEqualTo(2);
        assertThat(applications.findById(APP).orElseThrow().getOwnerSubject()).isEqualTo("customer-A");
        assertThat(read(APP,id,"customer-A", "").statusCode()).isEqualTo(200);
    }

    @Test
    void legacyUnassignedFilesStayDeniedToCustomersAndReadableToOfficers() throws Exception {
        String legacy=APP+"-legacy";
        var created=upload(legacy,"staff");
        assertThat(created.statusCode()).isEqualTo(201);
        String id=json.readTree(created.body()).get("documents").get(0).get("fileId").asString();
        assertThat(applications.findById(legacy).orElseThrow().getOwnerSubject()).isNull();
        assertThat(read(legacy,id,"customer-A", "").statusCode()).isEqualTo(403);
        assertThat(read(legacy,id,"staff", "").statusCode()).isEqualTo(200);
        assertThat(upload(legacy,"customer-A").statusCode()).isEqualTo(403);
        assertThat(applications.findById(legacy).orElseThrow().getOwnerSubject()).isNull();
    }

    @org.junit.jupiter.api.AfterAll
    static void removeOnlyThisRunsStorage() throws Exception {
        if (!Files.isDirectory(STORAGE)) return;
        try(var paths=Files.walk(STORAGE)) {
            for(var path:paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                if (!path.toAbsolutePath().normalize().startsWith(STORAGE)) throw new IllegalStateException("Unsafe cleanup");
                Files.deleteIfExists(path);
            }
        }
    }
}

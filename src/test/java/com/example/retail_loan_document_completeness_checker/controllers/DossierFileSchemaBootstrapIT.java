package com.example.retail_loan_document_completeness_checker.controllers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariables;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.DriverManager;

import static org.assertj.core.api.Assertions.assertThat;

/** Synthetic bootstrap from the pinned develop entities; not a deployed schema export. */
@EnabledIfEnvironmentVariables({
        @EnabledIfEnvironmentVariable(named = "UNIT02_87_SCHEMA_BOOTSTRAP", matches = "true"),
        @EnabledIfEnvironmentVariable(named = "UNIT02_87_SQLSERVER_IT_URL", matches =
                "jdbc:sqlserver://127\\.0\\.0\\.1:11434;databaseName=RetailLoanFile87_IT;encrypt=false")
})
@SpringBootTest(properties = "debug=false")
class DossierFileSchemaBootstrapIT {
    @Autowired JdbcTemplate jdbc;

    @DynamicPropertySource
    static void bootstrapEmptyDatabaseOnly(DynamicPropertyRegistry registry) throws Exception {
        String url = System.getenv("UNIT02_87_SQLSERVER_IT_URL");
        String username = System.getenv("UNIT02_87_SQLSERVER_IT_USER");
        String password = System.getenv("UNIT02_87_SQLSERVER_IT_PASSWORD");
        try (var connection = DriverManager.getConnection(url, username, password);
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT DB_NAME(), COUNT(*) FROM sys.tables WHERE is_ms_shipped=0")) {
            rows.next();
            if (!"RetailLoanFile87_IT".equals(rows.getString(1)) || rows.getInt(2) != 0) {
                throw new IllegalStateException("Bootstrap requires the named empty disposable database");
            }
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> username);
        registry.add("spring.datasource.password", () -> password);
        registry.add("spring.datasource.driver-class-name", () -> "com.microsoft.sqlserver.jdbc.SQLServerDriver");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-only");
        registry.add("spring.jpa.properties.hibernate.hbm2ddl.halt_on_error", () -> "true");
        registry.add("app.camunda.enabled", () -> "false");
        registry.add("app.storage.location", () -> "target/file87-schema-bootstrap");
    }

    @Test
    void schemaIncludesDevelopOcrColumns() {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys.tables WHERE is_ms_shipped=0", Integer.class))
                .isEqualTo(7);
        assertThat(jdbc.queryForList("""
                SELECT name FROM sys.columns WHERE object_id=OBJECT_ID('dbo.completeness_results')
                """, String.class)).contains("document_class", "confidence", "matched_keywords", "ocr_used", "needs_review");
    }
}

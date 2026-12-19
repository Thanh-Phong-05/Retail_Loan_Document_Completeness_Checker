package com.example.retail_loan_document_completeness_checker.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(
        named = "OCR_WORKER_SQLSERVER_SCHEMA_BOOTSTRAP_ENABLED",
        matches = "true"
)
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "app.camunda.enabled=false"
})
@ActiveProfiles("ocr-worker-sqlserver-it")
class OcrWorkerSqlServerSchemaBootstrapIT {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void createsJpaSchemaOnlyInDedicatedOcrWorkerDatabase() {
        assertThat(jdbc.queryForObject("SELECT DB_NAME()", String.class))
                .isEqualTo("RetailLoanOcrWorkerIT");

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys.tables WHERE is_ms_shipped=0",
                Integer.class
        )).isGreaterThan(0);
    }
}

package com.example.retail_loan_document_completeness_checker.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Đồng bộ CHECK constraint trên SQL Server khi enum CompletenessStatus (bổ sung STALE)
 * hoặc StaleReasonCode được mở rộng trên database đã tồn tại sẵn.
 * Hibernate ddl-auto=update thêm cột mới nhưng không tự cập nhật CHECK constraint cũ.
 */
@Component
@Order(0)
public class StaleSchemaConstraintSynchronizer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StaleSchemaConstraintSynchronizer.class);

    private static final String COMPLETENESS_CHECK_EXPR =
            "([completeness_status] IS NULL OR [completeness_status] IN "
                    + "('INCOMPLETE','REVIEW_NEEDED','READY_FOR_CREDIT_REVIEW','STALE'))";

    private static final String STALE_REASON_CHECK_EXPR =
            "([stale_reason_code] IS NULL OR [stale_reason_code] IN "
                    + "('FILE_ADDED_OR_REPLACED','MANIFEST_CHANGED','CONTEXT_CHANGED',"
                    + "'POLICY_VERSION_CHANGED','EVIDENCE_OR_EXCEPTION_EXPIRED'))";

    private static final String DECISION_TYPE_CHECK_EXPR =
            "([decision_type] IS NULL OR [decision_type] IN "
                    + "('SNAPSHOT_VERIFIED','EXCEPTION_REQUESTED','EXCEPTION_APPROVED',"
                    + "'EXCEPTION_REJECTED','MARKED_STALE','REOPENED'))";

    private final DataSource dataSource;

    public StaleSchemaConstraintSynchronizer(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) {
        try (Connection connection = dataSource.getConnection()) {
            String productName = connection.getMetaData().getDatabaseProductName();
            if (productName == null || !productName.toLowerCase().contains("sql server")) {
                return;
            }
            syncColumnCheckConstraint(
                    connection,
                    "applications",
                    "completeness_status",
                    "STALE",
                    "CK_Applications_CompletenessStatus_V2",
                    COMPLETENESS_CHECK_EXPR
            );
            syncColumnCheckConstraint(
                    connection,
                    "applications",
                    "stale_reason_code",
                    "FILE_ADDED_OR_REPLACED",
                    "CK_Applications_StaleReasonCode_V2",
                    STALE_REASON_CHECK_EXPR
            );
            syncColumnCheckConstraint(
                    connection,
                    "decision_history",
                    "stale_reason_code",
                    "FILE_ADDED_OR_REPLACED",
                    "CK_DecisionHistory_StaleReasonCode_V2",
                    STALE_REASON_CHECK_EXPR
            );
            syncColumnCheckConstraint(
                    connection,
                    "decision_history",
                    "decision_type",
                    "SNAPSHOT_VERIFIED",
                    "CK_DecisionHistory_DecisionType_V2",
                    DECISION_TYPE_CHECK_EXPR
            );
        } catch (Exception ex) {
            log.warn("Could not synchronize SQL Server STALE CHECK constraints automatically: {}", ex.getMessage());
        }
    }

    private void syncColumnCheckConstraint(
            Connection connection,
            String tableName,
            String columnName,
            String requiredToken,
            String newConstraintName,
            String newCheckExpr
    ) throws Exception {
        String query = """
                SELECT cc.name, cc.definition
                FROM sys.check_constraints cc
                JOIN sys.columns c
                  ON cc.parent_object_id = c.object_id
                 AND cc.parent_column_id = c.column_id
                WHERE cc.parent_object_id = OBJECT_ID(?)
                  AND c.name = ?
                """;

        List<String> outdatedConstraints = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(query)) {
            ps.setString(1, "dbo." + tableName);
            ps.setString(2, columnName);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String constraintName = rs.getString("name");
                    String definition = rs.getString("definition");
                    if (definition == null || !definition.contains(requiredToken)) {
                        outdatedConstraints.add(constraintName);
                    }
                }
            }
        }

        if (outdatedConstraints.isEmpty()) {
            return;
        }

        try (Statement st = connection.createStatement()) {
            for (String oldName : outdatedConstraints) {
                String safeOldName = oldName.replace("]", "]]");
                st.execute("ALTER TABLE dbo.[" + tableName + "] DROP CONSTRAINT [" + safeOldName + "]");
                log.info("Dropped outdated SQL Server CHECK constraint {} on dbo.{}.{}",
                        oldName, tableName, columnName);
            }
            st.execute("ALTER TABLE dbo.[" + tableName + "] WITH CHECK ADD CONSTRAINT ["
                    + newConstraintName + "] CHECK " + newCheckExpr);
            log.info("Added updated SQL Server CHECK constraint {} on dbo.{}.{}",
                    newConstraintName, tableName, columnName);
        }
    }
}

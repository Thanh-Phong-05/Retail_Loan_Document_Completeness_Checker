package com.example.retail_loan_document_completeness_checker.services;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;

public class WorkerConnectionLossProcess {

    public static void main(String[] args) throws Exception {

        if (args.length != 2) {
            throw new IllegalArgumentException(
                    "Expected JDBC URL and idempotency key"
            );
        }

        String jdbcUrl = args[0];
        String idempotencyKey = args[1];

        String username = System.getenv("DB_USERNAME");
        String password = System.getenv("DB_PASSWORD");

        if (username == null || password == null) {
            throw new IllegalStateException(
                    "DB_USERNAME or DB_PASSWORD is missing"
            );
        }

        Connection connection = DriverManager.getConnection(
                jdbcUrl,
                username,
                password
        );

        connection.setAutoCommit(false);

        try (PreparedStatement statement = connection.prepareStatement("""
                UPDATE dbo.WorkerExecutionLogs
                SET status = 'COMPLETED',
                    result_payload = ?
                WHERE idempotency_key = ?
                  AND status = 'PROCESSING'
                """)) {

            statement.setString(1, "{\"connectionLossTest\":true}");
            statement.setString(2, idempotencyKey);

            int updated = statement.executeUpdate();

            if (updated != 1) {
                throw new IllegalStateException(
                        "Expected one updated execution log, got " + updated
                );
            }

            System.out.println("UPDATE_EXECUTED");
            System.out.flush();
        }

        // Simulate SQL connection loss before transaction commit.
        connection.abort(Runnable::run);

        System.out.println("CONNECTION_ABORTED");
        System.out.flush();

        try {
            connection.commit();

            throw new IllegalStateException(
                    "Commit unexpectedly succeeded after connection abort"
            );

        } catch (SQLException expected) {
            System.out.println("COMMIT_FAILED_AS_EXPECTED");
            System.out.flush();
        }
    }
}
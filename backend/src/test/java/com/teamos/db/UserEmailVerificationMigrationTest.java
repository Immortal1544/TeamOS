package com.teamos.db;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UserEmailVerificationMigrationTest {

    @Test
    void v10GrandfathersExistingUsersAndLeavesLaterUsersUnverified() throws SQLException {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")) {
            postgres.start();
            migrateTo(postgres, "9");
            try (Connection connection = DriverManager.getConnection(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 Statement statement = connection.createStatement()) {
                insertUser(statement, "first@example.com", "NULL", "NULL", false);
                insertUser(statement, "second@example.com", "NULL", "NULL", false);

                migrateTo(postgres, "10");

                assertEquals(2, count(statement, """
                        email_verification_source = 'GRANDFATHERED'
                        and email_verified_at is not null
                        """));

                insertUser(statement, "later@example.com", "NULL", "NULL", false);
                assertEquals(1, count(statement, """
                        email = 'later@example.com'
                        and email_verified_at is null
                        and email_verification_source is null
                        """));

                assertViolates(
                        "ck_users_email_verification_pair",
                        () -> insertUser(statement, "time-only@example.com",
                                "CURRENT_TIMESTAMP", "NULL", true)
                );
                assertViolates(
                        "ck_users_email_verification_pair",
                        () -> insertUser(statement, "source-only@example.com",
                                "NULL", "'LINK'", true)
                );
                assertViolates(
                        "ck_users_email_verification_source",
                        () -> insertUser(statement, "unknown@example.com",
                                "CURRENT_TIMESTAMP", "'MANUAL'", true)
                );
            }
        }
    }

    private static void migrateTo(PostgreSQLContainer<?> postgres, String version) {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion(version))
                .load()
                .migrate();
    }

    private static void insertUser(
            Statement statement,
            String email,
            String verifiedAt,
            String source,
            boolean includeVerification
    ) throws SQLException {
        String columns = includeVerification
                ? ", email_verified_at, email_verification_source" : "";
        String values = includeVerification ? ", " + verifiedAt + ", " + source : "";
        statement.executeUpdate(
                "insert into users (id, email, password_hash" + columns + ") values "
                        + "(gen_random_uuid(), '" + email + "', 'test-hash'" + values + ")"
        );
    }

    private static int count(Statement statement, String condition) throws SQLException {
        try (ResultSet result = statement.executeQuery(
                "select count(*) from users where " + condition)) {
            result.next();
            return result.getInt(1);
        }
    }

    private static void assertViolates(String constraint, SqlAction action) {
        SQLException exception = assertThrows(SQLException.class, action::run);
        assertTrue(exception.getMessage().contains(constraint), exception.getMessage());
    }

    private interface SqlAction {
        void run() throws SQLException;
    }
}

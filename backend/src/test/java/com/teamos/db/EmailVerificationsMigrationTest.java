package com.teamos.db;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmailVerificationsMigrationTest {

    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16-alpine");
    private static final String LIVE_INDEX = "uq_email_verifications_live_user";

    private static int usersBeforeUpgrade;
    private static int usersAfterUpgrade;
    private static int verificationsAfterUpgrade;

    private Connection connection;
    private Statement statement;

    @BeforeAll
    static void upgradeADatabaseThatAlreadyHasUsers() throws SQLException {
        POSTGRES.start();
        migrateTo("10");
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            insertUser(statement);
            insertUser(statement);
            usersBeforeUpgrade = count(statement, "users");
            migrateTo("11");
            usersAfterUpgrade = count(statement, "users");
            verificationsAfterUpgrade = count(statement, "email_verifications");
        }
    }

    @AfterAll
    static void stopDatabase() {
        POSTGRES.stop();
    }

    @BeforeEach
    void openConnection() throws SQLException {
        connection = connect();
        statement = connection.createStatement();
        statement.executeUpdate("delete from email_verifications");
    }

    @AfterEach
    void closeConnection() throws SQLException {
        statement.close();
        connection.close();
    }

    @Test
    void upgradeKeepsUsersAndStartsWithAnEmptyTable() {
        assertEquals(2, usersBeforeUpgrade);
        assertEquals(2, usersAfterUpgrade);
        assertEquals(0, verificationsAfterUpgrade);
    }

    @Test
    void databaseSuppliesIssuedAt() throws SQLException {
        insert(statement, row(insertUser(statement)));

        assertEquals(1, count(statement, """
                email_verifications where issued_at is not null
                and issued_at <= clock_timestamp()
                and issued_at > clock_timestamp() - interval '1 minute'
                """));
    }

    @Test
    void everyStatusHasAValidRepresentation() throws SQLException {
        for (Map<String, String> valid : new Row[] {
                row(insertUser(statement)),
                processing(insertUser(statement)),
                retry(insertUser(statement)),
                sent(insertUser(statement)),
                failed(insertUser(statement)),
                cancelled(insertUser(statement)),
                sent(insertUser(statement)).with("consumed_at", "clock_timestamp()"),
                failed(insertUser(statement)).with("consumed_at", "clock_timestamp()"),
                sent(insertUser(statement)).with("invalidated_at", "clock_timestamp()")
        }) {
            insert(statement, valid);
        }

        assertEquals(9, count(statement, "email_verifications"));
        assertEquals(6, count(statement,
                "(select distinct status from email_verifications) statuses"));
    }

    @Test
    void eachCheckConstraintRejectsItsViolation() throws SQLException {
        UUID user = insertUser(statement);

        assertRejected("ck_email_verifications_token_hash",
                row(user).with("token_hash", "'not-a-hash'"));
        assertRejected("ck_email_verifications_issue_reason",
                row(user).with("issue_reason", "'OTHER'"));
        assertRejected("ck_email_verifications_status",
                failed(user).with("status", "'OTHER'"));
        assertRejected("ck_email_verifications_expiry",
                row(user).with("expires_at", "clock_timestamp() - interval '1 hour'"));
        assertRejected("ck_email_verifications_closed_once",
                failed(user)
                        .with("consumed_at", "clock_timestamp()")
                        .with("invalidated_at", "clock_timestamp()"));
        assertRejected("ck_email_verifications_consumed_before_expiry",
                failed(user).with("consumed_at", "clock_timestamp() + interval '2 days'"));
        assertRejected("ck_email_verifications_closed_not_active",
                row(user).with("invalidated_at", "clock_timestamp()"));
        assertRejected("ck_email_verifications_closed_not_active",
                retry(user).with("consumed_at", "clock_timestamp()"));
        assertRejected("ck_email_verifications_cancelled_is_closed",
                cancelled(user).with("invalidated_at", "NULL"));
        assertRejected("ck_email_verifications_attempt_count",
                row(user).with("attempt_count", "-1"));
        assertRejected("ck_email_verifications_lease",
                processing(user).with("lease_expires_at", "NULL"));
        assertRejected("ck_email_verifications_lease",
                row(user).with("lease_expires_at", "clock_timestamp()"));
        assertRejected("ck_email_verifications_provider_message",
                sent(user).with("provider_message_id", "NULL"));
        assertRejected("ck_email_verifications_provider_message",
                failed(user).with("provider_message_id", "'message-id'"));
        assertRejected("ck_email_verifications_token_material",
                row(user).with("token_ciphertext", "NULL"));
        assertRejected("ck_email_verifications_token_material",
                row(user).with("token_ciphertext", "decode(repeat('ab', 15), 'hex')"));
        assertRejected("ck_email_verifications_token_material",
                row(user).with("encryption_nonce", "decode(repeat('ab', 11), 'hex')"));
        assertRejected("ck_email_verifications_token_material",
                row(user).with("encryption_key_id", "'  '"));
        assertRejected("ck_email_verifications_token_material",
                failed(user).with("token_ciphertext", "decode(repeat('ab', 16), 'hex')"));

        assertEquals(0, count(statement, "email_verifications"));
    }

    @Test
    void tokenHashIsUniqueAcrossUsers() throws SQLException {
        Row first = row(insertUser(statement));
        insert(statement, first);

        assertRejected("uq_email_verifications_token_hash",
                row(insertUser(statement)).with("token_hash", first.get("token_hash")));
    }

    @Test
    void sentFailedAndExpiredRowsStayLiveUntilClosed() throws SQLException {
        Row[] unclosed = {
                sent(insertUser(statement)),
                failed(insertUser(statement)),
                failed(insertUser(statement))
                        .with("issued_at", "clock_timestamp() - interval '2 days'")
                        .with("expires_at", "clock_timestamp() - interval '1 day'")
        };
        for (Row existing : unclosed) {
            insert(statement, existing);
            String user = existing.get("user_id");

            assertRejected(LIVE_INDEX, row(user));

            statement.executeUpdate("update email_verifications set invalidated_at = "
                    + "clock_timestamp() where user_id = " + user);
            insert(statement, row(user));
        }
    }

    @Test
    void userWithAVerificationCannotBeDeleted() throws SQLException {
        UUID user = insertUser(statement);
        insert(statement, row(user));

        SQLException exception = assertThrows(SQLException.class, () ->
                statement.executeUpdate("delete from users where id = '" + user + "'"));

        assertTrue(exception.getMessage().contains("fk_email_verifications_user"));
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void concurrentIssuersForOneUserCannotBothSucceed() throws Exception {
        UUID user = insertUser(statement);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection holder = connect(); Connection waiter = connect();
             Statement holderStatement = holder.createStatement();
             Statement waiterStatement = waiter.createStatement()) {
            int holderPid = backendPid(holderStatement);
            int waiterPid = backendPid(waiterStatement);
            holder.setAutoCommit(false);
            insert(holderStatement, row(user));

            Future<?> second = executor.submit(() -> {
                insert(waiterStatement, row(user));
                return null;
            });
            awaitBlocked(waiterPid, holderPid);
            holder.commit();

            ExecutionException failure = assertThrows(
                    ExecutionException.class,
                    () -> second.get(30, TimeUnit.SECONDS)
            );
            assertTrue(failure.getCause().getMessage().contains(LIVE_INDEX));
            assertEquals(1, count(statement, "email_verifications"));
        } finally {
            executor.shutdownNow();
        }
    }

    private void awaitBlocked(int waiterPid, int holderPid) throws SQLException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < deadline) {
            if (count(statement, "pg_stat_activity where pid = " + waiterPid
                    + " and " + holderPid + " = any(pg_blocking_pids(pid))") == 1) {
                return;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
        throw new AssertionError("Second insert never waited on the first");
    }

    private void assertRejected(String constraint, Row row) {
        SQLException exception = assertThrows(SQLException.class, () -> insert(statement, row));
        assertTrue(exception.getMessage().contains(constraint), exception.getMessage());
    }

    /** A valid, live QUEUED row; tests override individual column expressions. */
    private static Row row(UUID userId) {
        return row("'" + userId + "'");
    }

    private static Row row(String userIdLiteral) {
        Row row = new Row();
        row.put("id", "gen_random_uuid()");
        row.put("user_id", userIdLiteral);
        row.put("issue_reason", "'REGISTRATION'");
        row.put("token_hash", "'" + (UUID.randomUUID().toString()
                + UUID.randomUUID()).replace("-", "") + "'");
        row.put("expires_at", "clock_timestamp() + interval '1 day'");
        row.put("status", "'QUEUED'");
        row.put("next_attempt_at", "clock_timestamp()");
        row.put("token_ciphertext", "decode(repeat('ab', 16), 'hex')");
        row.put("encryption_nonce", "decode(repeat('cd', 12), 'hex')");
        row.put("encryption_key_id", "'key-v1'");
        return row;
    }

    private static Row processing(UUID userId) {
        return row(userId)
                .with("status", "'PROCESSING'")
                .with("attempt_count", "1")
                .with("lease_expires_at", "clock_timestamp() + interval '2 minutes'");
    }

    private static Row retry(UUID userId) {
        return row(userId).with("status", "'RETRY'").with("attempt_count", "1");
    }

    private static Row sent(UUID userId) {
        return withoutMaterial(row(userId))
                .with("status", "'SENT'")
                .with("attempt_count", "1")
                .with("provider_message_id", "'message-id'");
    }

    private static Row failed(UUID userId) {
        return withoutMaterial(row(userId)).with("status", "'FAILED'").with("attempt_count", "8");
    }

    private static Row cancelled(UUID userId) {
        return withoutMaterial(row(userId))
                .with("status", "'CANCELLED'")
                .with("invalidated_at", "clock_timestamp()");
    }

    private static Row withoutMaterial(Row row) {
        return row.with("token_ciphertext", "NULL")
                .with("encryption_nonce", "NULL")
                .with("encryption_key_id", "NULL");
    }

    private static void insert(Statement statement, Map<String, String> row) throws SQLException {
        statement.executeUpdate("insert into email_verifications ("
                + String.join(", ", row.keySet()) + ") values ("
                + String.join(", ", row.values()) + ")");
    }

    private static UUID insertUser(Statement statement) throws SQLException {
        UUID id = UUID.randomUUID();
        statement.executeUpdate("insert into users (id, email, password_hash) values ('"
                + id + "', '" + id + "@example.com', 'test-hash')");
        return id;
    }

    private static int count(Statement statement, String from) throws SQLException {
        try (ResultSet result = statement.executeQuery("select count(*) from " + from)) {
            result.next();
            return result.getInt(1);
        }
    }

    private static int backendPid(Statement statement) throws SQLException {
        try (ResultSet result = statement.executeQuery("select pg_backend_pid()")) {
            result.next();
            return result.getInt(1);
        }
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void migrateTo(String version) {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion(version))
                .load()
                .migrate();
    }

    private static final class Row extends LinkedHashMap<String, String> {

        Row with(String column, String expression) {
            put(column, expression);
            return this;
        }
    }
}

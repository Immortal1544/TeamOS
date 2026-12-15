package com.teamos.membership.service;

import com.teamos.user.util.EmailNormalizer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCallback;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;
import java.util.UUID;

/**
 * Acquires the shared PostgreSQL transaction-scoped lock for an organization/email pair.
 * A SHA-256 digest is reduced to PostgreSQL's 64-bit advisory-lock key. For N distinct scopes,
 * the approximate birthday-bound collision probability is N(N-1)/2^65; a collision can only
 * make unrelated pairs wait because all data queries remain fully scoped.
 */
@Service
public class OrganizationEmailLockService {

    private static final byte[] KEY_DOMAIN =
            "teamos:organization-email-lock:v1".getBytes(StandardCharsets.UTF_8);
    private static final String LOCK_SQL = "SELECT pg_advisory_xact_lock(?)";

    private final JdbcTemplate jdbcTemplate;

    public OrganizationEmailLockService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "JdbcTemplate must not be null");
    }

    public void acquire(UUID organizationId, String email) {
        Objects.requireNonNull(organizationId, "Organization ID must not be null");
        String normalizedEmail = EmailNormalizer.normalize(email);
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Organization email lock requires an active transaction");
        }

        long lockKey = deriveLockKey(organizationId, normalizedEmail);
        PreparedStatementCreator statementCreator = connection -> {
            var statement = connection.prepareStatement(LOCK_SQL);
            statement.setLong(1, lockKey);
            return statement;
        };
        PreparedStatementCallback<Void> callback = statement -> {
            statement.execute();
            return null;
        };
        jdbcTemplate.execute(statementCreator, callback);
    }

    private static long deriveLockKey(UUID organizationId, String normalizedEmail) {
        byte[] emailBytes = normalizedEmail.getBytes(StandardCharsets.UTF_8);
        ByteBuffer input = ByteBuffer.allocate(KEY_DOMAIN.length + Long.BYTES * 2
                + Integer.BYTES + emailBytes.length);
        input.put(KEY_DOMAIN);
        input.putLong(organizationId.getMostSignificantBits());
        input.putLong(organizationId.getLeastSignificantBits());
        input.putInt(emailBytes.length);
        input.put(emailBytes);

        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.array());
            return ByteBuffer.wrap(digest).getLong();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable");
        }
    }
}

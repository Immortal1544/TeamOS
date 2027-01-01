package com.teamos.auth.entity;

import com.teamos.common.crypto.AesGcmKeyRing;
import com.teamos.common.entity.AuditableEntity;
import com.teamos.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One issued email verification token and its delivery state. A row stays live, whatever its
 * delivery status or expiry, until it is consumed or invalidated.
 *
 * <p>The ID is assigned by the caller because encrypted token material is bound to it, so
 * saving merges: use the instance returned by the repository.
 */
@Entity
@Table(name = "email_verifications")
public class EmailVerification extends AuditableEntity {

    private static final int GCM_NONCE_LENGTH = 12;
    private static final int GCM_TAG_LENGTH = 16;
    private static final Pattern TOKEN_HASH_PATTERN = Pattern.compile("[0-9a-f]{64}");

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(name = "issue_reason", nullable = false, length = 20, updatable = false)
    private EmailVerificationIssueReason issueReason;

    @Column(name = "token_hash", nullable = false, length = 64, unique = true, updatable = false)
    private String tokenHash;

    /** Set by the database clock; available once the insert has been flushed. */
    @Generated(event = EventType.INSERT)
    @Column(name = "issued_at", nullable = false, insertable = false, updatable = false)
    private Instant issuedAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(name = "invalidated_at")
    private Instant invalidatedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private EmailVerificationStatus status;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    @Column(name = "provider_message_id", length = 255)
    private String providerMessageId;

    @Column(name = "token_ciphertext", columnDefinition = "BYTEA")
    private byte[] tokenCiphertext;

    @Column(name = "encryption_nonce", columnDefinition = "BYTEA")
    private byte[] encryptionNonce;

    @Column(name = "encryption_key_id", length = 100)
    private String encryptionKeyId;

    protected EmailVerification() {
    }

    /**
     * Creates a row awaiting delivery. {@code nextAttemptAt} and {@code expiresAt} must be
     * derived from the database clock, which is also the source of {@code issued_at}.
     */
    public static EmailVerification queued(
            UUID id,
            User user,
            EmailVerificationIssueReason issueReason,
            String tokenHash,
            AesGcmKeyRing.Sealed encryptedToken,
            Instant nextAttemptAt,
            Instant expiresAt
    ) {
        EmailVerification verification = new EmailVerification();
        verification.id = Objects.requireNonNull(id, "ID must not be null");
        verification.user = Objects.requireNonNull(user, "User must not be null");
        Objects.requireNonNull(user.getId(), "User must already be persisted");
        verification.issueReason = Objects.requireNonNull(issueReason, "Issue reason must not be null");
        if (tokenHash == null || !TOKEN_HASH_PATTERN.matcher(tokenHash).matches()) {
            throw new IllegalArgumentException("Token hash is invalid");
        }
        verification.tokenHash = tokenHash;

        Objects.requireNonNull(encryptedToken, "Encrypted token must not be null");
        String keyId = encryptedToken.keyId();
        byte[] nonce = encryptedToken.nonce();
        byte[] ciphertext = encryptedToken.ciphertext();
        if (!AesGcmKeyRing.isValidKeyId(keyId)) {
            throw new IllegalArgumentException("Encryption key ID is invalid");
        }
        if (nonce.length != GCM_NONCE_LENGTH) {
            throw new IllegalArgumentException("Encryption nonce is invalid");
        }
        if (ciphertext.length < GCM_TAG_LENGTH) {
            throw new IllegalArgumentException("Token ciphertext is invalid");
        }
        verification.encryptionKeyId = keyId;
        verification.encryptionNonce = nonce;
        verification.tokenCiphertext = ciphertext;

        verification.status = EmailVerificationStatus.QUEUED;
        verification.nextAttemptAt = Objects.requireNonNull(
                nextAttemptAt,
                "Next attempt time must not be null"
        ).truncatedTo(ChronoUnit.MICROS);
        verification.expiresAt = Objects.requireNonNull(expiresAt, "Expiry must not be null")
                .truncatedTo(ChronoUnit.MICROS);
        return verification;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return user.getId();
    }

    public EmailVerificationIssueReason getIssueReason() {
        return issueReason;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public Instant getIssuedAt() {
        return issuedAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getConsumedAt() {
        return consumedAt;
    }

    public Instant getInvalidatedAt() {
        return invalidatedAt;
    }

    public EmailVerificationStatus getStatus() {
        return status;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public Instant getLeaseExpiresAt() {
        return leaseExpiresAt;
    }

    public String getProviderMessageId() {
        return providerMessageId;
    }

    public byte[] getTokenCiphertext() {
        return tokenCiphertext == null ? null : tokenCiphertext.clone();
    }

    public byte[] getEncryptionNonce() {
        return encryptionNonce == null ? null : encryptionNonce.clone();
    }

    public String getEncryptionKeyId() {
        return encryptionKeyId;
    }

    @Override
    public String toString() {
        return "EmailVerification[id=" + id + ", status=" + status + ", secrets=<redacted>]";
    }
}

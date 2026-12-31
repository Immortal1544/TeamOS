package com.teamos.membership.entity;

import com.teamos.common.entity.AuditableEntity;
import com.teamos.membership.crypto.InvitationEncryptionContext;
import com.teamos.membership.crypto.InvitationTokenEncryptionService.EncryptedInvitationToken;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "invitation_email_outbox")
public class InvitationEmailOutbox extends AuditableEntity {

    private static final int GCM_NONCE_LENGTH = 12;
    private static final int GCM_TAG_LENGTH = 16;

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invitation_id", nullable = false, updatable = false, unique = true)
    private OrganizationInvitation invitation;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private InvitationEmailOutboxStatus status;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "attempts_in_delivery_generation", nullable = false)
    private int attemptsInDeliveryGeneration;

    @Column(name = "delivery_generation", nullable = false)
    private int deliveryGeneration;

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

    protected InvitationEmailOutbox() {
    }

    public static InvitationEmailOutbox queued(
            InvitationEncryptionContext context,
            OrganizationInvitation invitation,
            EncryptedInvitationToken encryptedToken,
            Instant nextAttemptAt
    ) {
        Objects.requireNonNull(context, "Encryption context must not be null");
        InvitationEmailOutbox outbox = new InvitationEmailOutbox();
        outbox.invitation = Objects.requireNonNull(invitation, "Invitation must not be null");
        Objects.requireNonNull(encryptedToken, "Encrypted token must not be null");
        if (!context.equals(encryptedToken.context())) {
            throw new IllegalArgumentException("Encrypted token context does not match outbox context");
        }
        if (!context.invitationId().equals(invitation.getId())) {
            throw new IllegalArgumentException("Invitation does not match encryption context");
        }
        outbox.id = context.outboxId();
        outbox.encryptionKeyId = requireKeyId(encryptedToken.keyId());
        outbox.encryptionNonce = validateNonce(encryptedToken.nonce());
        outbox.tokenCiphertext = validateCiphertext(encryptedToken.ciphertext());
        outbox.status = InvitationEmailOutboxStatus.QUEUED;
        outbox.attemptCount = 0;
        outbox.nextAttemptAt = Objects.requireNonNull(
                nextAttemptAt,
                "Next attempt time must not be null"
        );
        return outbox;
    }

    private static String requireKeyId(String keyId) {
        Objects.requireNonNull(keyId, "Encryption key ID must not be null");
        if (keyId.isBlank() || keyId.length() > 100) {
            throw new IllegalArgumentException("Encryption key ID is invalid");
        }
        return keyId;
    }

    private static byte[] validateNonce(byte[] nonce) {
        Objects.requireNonNull(nonce, "Encryption nonce must not be null");
        if (nonce.length != GCM_NONCE_LENGTH) {
            throw new IllegalArgumentException("Encryption nonce is invalid");
        }
        return nonce.clone();
    }

    private static byte[] validateCiphertext(byte[] ciphertext) {
        Objects.requireNonNull(ciphertext, "Token ciphertext must not be null");
        if (ciphertext.length < GCM_TAG_LENGTH) {
            throw new IllegalArgumentException("Token ciphertext is invalid");
        }
        return ciphertext.clone();
    }

    public UUID getId() {
        return id;
    }

    public UUID getInvitationId() {
        return invitation.getId();
    }

    public InvitationEncryptionContext getEncryptionContext() {
        return new InvitationEncryptionContext(id, invitation.getId());
    }

    public InvitationEmailOutboxStatus getStatus() {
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

    public Instant claim(Instant now, Instant newLeaseExpiresAt) {
        Objects.requireNonNull(now, "Claim time must not be null");
        Objects.requireNonNull(newLeaseExpiresAt, "Lease expiration must not be null");
        if (status != InvitationEmailOutboxStatus.QUEUED
                && status != InvitationEmailOutboxStatus.RETRY) {
            throw new IllegalStateException("Outbox record is not eligible for claiming");
        }
        if (nextAttemptAt != null && nextAttemptAt.isAfter(now)) {
            throw new IllegalStateException("Outbox record is not yet due");
        }
        if (!newLeaseExpiresAt.isAfter(now)) {
            throw new IllegalArgumentException("Lease expiration must be in the future");
        }
        attemptCount = Math.incrementExact(attemptCount);
        attemptsInDeliveryGeneration = Math.incrementExact(attemptsInDeliveryGeneration);
        status = InvitationEmailOutboxStatus.PROCESSING;
        leaseExpiresAt = newLeaseExpiresAt;
        return leaseExpiresAt;
    }

    public boolean recoverExpiredLease(Instant now, Instant retryAt, int maximumAttempts) {
        Objects.requireNonNull(now, "Recovery time must not be null");
        Objects.requireNonNull(retryAt, "Retry time must not be null");
        if (maximumAttempts < 1) {
            throw new IllegalArgumentException("Maximum attempts must be positive");
        }
        if (status != InvitationEmailOutboxStatus.PROCESSING
                || leaseExpiresAt == null
                || leaseExpiresAt.isAfter(now)) {
            return false;
        }
        leaseExpiresAt = null;
        if (attemptsInDeliveryGeneration >= maximumAttempts) {
            status = InvitationEmailOutboxStatus.FAILED;
        } else {
            status = InvitationEmailOutboxStatus.RETRY;
            nextAttemptAt = retryAt;
        }
        return true;
    }

    public boolean recoverExpiredLease(Instant now, Instant retryAt) {
        return recoverExpiredLease(now, retryAt, 8);
    }

    /** Returns false when the caller no longer owns this claim attempt. */
    public boolean markSent(int expectedAttemptNumber, Instant now, String messageId) {
        Objects.requireNonNull(now, "Completion time must not be null");
        if (status != InvitationEmailOutboxStatus.PROCESSING
                || attemptCount != expectedAttemptNumber
                || leaseExpiresAt == null
                || !leaseExpiresAt.isAfter(now)) {
            return false;
        }
        Objects.requireNonNull(messageId, "Provider message ID must not be null");
        if (messageId.isBlank() || messageId.length() > 255) {
            throw new IllegalArgumentException("Provider message ID is invalid");
        }
        status = InvitationEmailOutboxStatus.SENT;
        leaseExpiresAt = null;
        providerMessageId = messageId;
        tokenCiphertext = null;
        encryptionNonce = null;
        encryptionKeyId = null;
        return true;
    }

    public boolean markRetryableFailure(
            int expectedAttemptNumber,
            Instant now,
            Instant retryAt,
            int maximumAttempts
    ) {
        Objects.requireNonNull(now, "Failure time must not be null");
        Objects.requireNonNull(retryAt, "Retry time must not be null");
        if (maximumAttempts < 1) {
            throw new IllegalArgumentException("Maximum attempts must be positive");
        }
        if (status != InvitationEmailOutboxStatus.PROCESSING
                || attemptCount != expectedAttemptNumber
                || leaseExpiresAt == null
                || !leaseExpiresAt.isAfter(now)) {
            return false;
        }
        leaseExpiresAt = null;
        if (attemptsInDeliveryGeneration >= maximumAttempts) {
            status = InvitationEmailOutboxStatus.FAILED;
        } else {
            if (!retryAt.isAfter(now)) {
                throw new IllegalArgumentException("Retry time must be in the future");
            }
            status = InvitationEmailOutboxStatus.RETRY;
            nextAttemptAt = retryAt;
        }
        return true;
    }

    /** Returns false when the caller no longer owns this claim attempt. */
    public boolean markFailed(int expectedAttemptNumber, Instant now) {
        Objects.requireNonNull(now, "Completion time must not be null");
        if (status != InvitationEmailOutboxStatus.PROCESSING
                || attemptCount != expectedAttemptNumber
                || leaseExpiresAt == null
                || !leaseExpiresAt.isAfter(now)) {
            return false;
        }
        status = InvitationEmailOutboxStatus.FAILED;
        leaseExpiresAt = null;
        return true;
    }

    public boolean cancelDelivery() {
        if (status != InvitationEmailOutboxStatus.QUEUED
                && status != InvitationEmailOutboxStatus.RETRY
                && status != InvitationEmailOutboxStatus.PROCESSING) {
            return false;
        }
        status = InvitationEmailOutboxStatus.CANCELLED;
        leaseExpiresAt = null;
        tokenCiphertext = null;
        encryptionNonce = null;
        encryptionKeyId = null;
        return true;
    }

    public boolean cancelIfCurrentClaim(int expectedAttemptNumber, Instant now) {
        Objects.requireNonNull(now, "Cancellation time must not be null");
        if (status != InvitationEmailOutboxStatus.PROCESSING
                || attemptCount != expectedAttemptNumber
                || leaseExpiresAt == null
                || !leaseExpiresAt.isAfter(now)) {
            return false;
        }
        return cancelDelivery();
    }

    public boolean queueManualResend(Instant now) {
        Objects.requireNonNull(now, "Resend time must not be null");
        if (status != InvitationEmailOutboxStatus.FAILED) {
            return false;
        }
        if (tokenCiphertext == null || encryptionNonce == null || encryptionKeyId == null) {
            throw new IllegalStateException("Failed outbox record has no encrypted invitation token");
        }
        deliveryGeneration = Math.incrementExact(deliveryGeneration);
        attemptsInDeliveryGeneration = 0;
        nextAttemptAt = now;
        providerMessageId = null;
        status = InvitationEmailOutboxStatus.QUEUED;
        return true;
    }

    public int getDeliveryGeneration() {
        return deliveryGeneration;
    }

    public int getAttemptsInDeliveryGeneration() {
        return attemptsInDeliveryGeneration;
    }
}

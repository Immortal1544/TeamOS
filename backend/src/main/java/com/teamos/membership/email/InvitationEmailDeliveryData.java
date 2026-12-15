package com.teamos.membership.email;

import com.teamos.membership.crypto.InvitationEncryptionContext;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record InvitationEmailDeliveryData(
        UUID outboxId,
        UUID invitationId,
        String recipientEmail,
        Instant expiresAt,
        String encryptionKeyId,
        byte[] encryptionNonce,
        byte[] tokenCiphertext
) {

    public InvitationEmailDeliveryData {
        Objects.requireNonNull(outboxId, "Outbox ID must not be null");
        Objects.requireNonNull(invitationId, "Invitation ID must not be null");
        Objects.requireNonNull(recipientEmail, "Recipient email must not be null");
        Objects.requireNonNull(expiresAt, "Expiry must not be null");
        Objects.requireNonNull(encryptionKeyId, "Encryption key ID must not be null");
        encryptionNonce = Objects.requireNonNull(
                encryptionNonce,
                "Encryption nonce must not be null"
        ).clone();
        tokenCiphertext = Objects.requireNonNull(
                tokenCiphertext,
                "Token ciphertext must not be null"
        ).clone();
    }

    @Override
    public byte[] encryptionNonce() {
        return encryptionNonce.clone();
    }

    @Override
    public byte[] tokenCiphertext() {
        return tokenCiphertext.clone();
    }

    public InvitationEncryptionContext encryptionContext() {
        return new InvitationEncryptionContext(outboxId, invitationId);
    }

    @Override
    public String toString() {
        return "InvitationEmailDeliveryData[outboxId=" + outboxId
                + ", invitationId=" + invitationId
                + ", recipientEmail=<redacted>, expiresAt=" + expiresAt
                + ", encryptionMaterial=<redacted>]";
    }
}

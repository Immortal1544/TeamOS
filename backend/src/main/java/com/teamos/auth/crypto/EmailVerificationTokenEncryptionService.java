package com.teamos.auth.crypto;

import com.teamos.auth.config.EmailVerificationProperties;
import com.teamos.common.crypto.AesGcmKeyRing;
import com.teamos.common.crypto.EncryptedPayloadIntegrityException;
import com.teamos.common.crypto.UnknownEncryptionKeyException;
import com.teamos.membership.crypto.InvitationEncryptionProperties;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Objects;
import java.util.UUID;

/**
 * Encrypts verification tokens awaiting delivery. It uses the same key ring configuration as
 * invitation tokens ({@code teamos.invitations.encryption}), separated by its own additional
 * authenticated data.
 *
 * <p>With issuance enabled, the keys are loaded at construction so that bad configuration stops
 * startup. With it disabled they are loaded only on first use, so that rows issued earlier stay
 * decryptable.
 */
@Component
public class EmailVerificationTokenEncryptionService {

    private static final String AAD_CONTEXT = "teamos:email-verification:v1";
    private static final String INVALID_TOKEN = "Encrypted verification token is invalid";

    private final InvitationEncryptionProperties encryptionProperties;
    private final SecureRandom secureRandom = new SecureRandom();
    private volatile AesGcmKeyRing cachedKeyRing;

    public EmailVerificationTokenEncryptionService(
            InvitationEncryptionProperties encryptionProperties,
            EmailVerificationProperties verificationProperties
    ) {
        this.encryptionProperties = Objects.requireNonNull(
                encryptionProperties,
                "Encryption properties must not be null"
        );
        if (verificationProperties.isEnabled()) {
            keyRing();
        }
    }

    public AesGcmKeyRing.Sealed encrypt(UUID verificationId, UUID userId, String rawToken) {
        byte[] additionalData = additionalData(verificationId, userId);
        Objects.requireNonNull(rawToken, "Raw token must not be null");
        AesGcmKeyRing keyRing = keyRing();
        try {
            return keyRing.encrypt(rawToken.getBytes(StandardCharsets.UTF_8), additionalData);
        } catch (IllegalStateException exception) {
            throw new IllegalStateException("Verification token encryption failed");
        }
    }

    /**
     * @throws UnknownEncryptionKeyException when the key ID is not configured
     * @throws EncryptedPayloadIntegrityException when the payload is malformed or not authentic
     * @throws IllegalStateException when the key ring configuration is invalid or the
     *         cryptographic provider fails
     */
    public String decrypt(
            UUID verificationId,
            UUID userId,
            String keyId,
            byte[] nonce,
            byte[] ciphertext
    ) {
        byte[] additionalData = additionalData(verificationId, userId);
        // A corrupt record is reported as such even when the key ring cannot be loaded.
        if (!AesGcmKeyRing.isWellFormedPayload(keyId, nonce, ciphertext)) {
            throw new EncryptedPayloadIntegrityException(INVALID_TOKEN);
        }
        AesGcmKeyRing keyRing = keyRing();
        try {
            return new String(
                    keyRing.decrypt(keyId, nonce, ciphertext, additionalData),
                    StandardCharsets.UTF_8
            );
        } catch (UnknownEncryptionKeyException exception) {
            throw new UnknownEncryptionKeyException(INVALID_TOKEN);
        } catch (EncryptedPayloadIntegrityException exception) {
            throw new EncryptedPayloadIntegrityException(INVALID_TOKEN);
        } catch (IllegalStateException exception) {
            throw new IllegalStateException("Verification token decryption failed");
        }
    }

    private AesGcmKeyRing keyRing() {
        AesGcmKeyRing current = cachedKeyRing;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (cachedKeyRing == null) {
                cachedKeyRing = loadKeyRing();
            }
            return cachedKeyRing;
        }
    }

    private AesGcmKeyRing loadKeyRing() {
        try {
            return new AesGcmKeyRing(
                    encryptionProperties.getActiveKeyId(),
                    encryptionProperties.getActiveKeyBase64(),
                    encryptionProperties.getPreviousKeys(),
                    secureRandom
            );
        } catch (RuntimeException exception) {
            throw new IllegalStateException(
                    "Email verification encryption configuration is invalid"
            );
        }
    }

    private static byte[] additionalData(UUID verificationId, UUID userId) {
        Objects.requireNonNull(verificationId, "Verification ID must not be null");
        Objects.requireNonNull(userId, "User ID must not be null");
        return (AAD_CONTEXT + ":" + verificationId + ":" + userId)
                .getBytes(StandardCharsets.UTF_8);
    }
}

package com.teamos.membership.crypto;

import com.teamos.common.crypto.AesGcmKeyRing;
import com.teamos.common.crypto.EncryptedPayloadIntegrityException;
import com.teamos.common.crypto.UnknownEncryptionKeyException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Objects;
import java.util.UUID;

@Component
public class InvitationTokenEncryptionService {

    private static final String AAD_CONTEXT = "teamos:organization-invitation-email-outbox:v1";
    private static final String INVALID_TOKEN = "Encrypted invitation token is invalid";

    private final InvitationEncryptionProperties properties;
    private final SecureRandom secureRandom;
    private volatile AesGcmKeyRing cachedKeyRing;

    @Autowired
    public InvitationTokenEncryptionService(InvitationEncryptionProperties properties) {
        this(properties, new SecureRandom());
    }

    InvitationTokenEncryptionService(
            InvitationEncryptionProperties properties,
            SecureRandom secureRandom
    ) {
        this.properties = Objects.requireNonNull(properties, "Encryption properties must not be null");
        this.secureRandom = Objects.requireNonNull(secureRandom, "SecureRandom must not be null");
    }

    public EncryptedInvitationToken encrypt(
            InvitationEncryptionContext context,
            String rawToken
    ) {
        Objects.requireNonNull(context, "Encryption context must not be null");
        Objects.requireNonNull(rawToken, "Raw token must not be null");
        AesGcmKeyRing keyRing = keyRing();
        try {
            AesGcmKeyRing.Sealed sealed = keyRing.encrypt(
                    rawToken.getBytes(StandardCharsets.UTF_8),
                    additionalData(context)
            );
            return new EncryptedInvitationToken(
                    context,
                    sealed.keyId(),
                    sealed.nonce(),
                    sealed.ciphertext()
            );
        } catch (IllegalStateException exception) {
            throw new IllegalStateException("Invitation token encryption failed");
        }
    }

    /**
     * @throws UnknownEncryptionKeyException when the key ID is not configured
     * @throws EncryptedPayloadIntegrityException when the payload is malformed or not authentic
     * @throws IllegalStateException when the key ring configuration is invalid or the
     *         cryptographic provider fails
     */
    public String decrypt(
            InvitationEncryptionContext context,
            String keyId,
            byte[] nonce,
            byte[] ciphertext
    ) {
        Objects.requireNonNull(context, "Encryption context must not be null");
        // A corrupt record is reported as such even when the key ring cannot be loaded.
        if (!AesGcmKeyRing.isWellFormedPayload(keyId, nonce, ciphertext)) {
            throw new EncryptedPayloadIntegrityException(INVALID_TOKEN);
        }
        AesGcmKeyRing keyRing = keyRing();
        try {
            return new String(
                    keyRing.decrypt(keyId, nonce, ciphertext, additionalData(context)),
                    StandardCharsets.UTF_8
            );
        } catch (UnknownEncryptionKeyException exception) {
            throw new UnknownEncryptionKeyException(INVALID_TOKEN);
        } catch (EncryptedPayloadIntegrityException exception) {
            throw new EncryptedPayloadIntegrityException(INVALID_TOKEN);
        } catch (IllegalStateException exception) {
            throw new IllegalStateException("Invitation token decryption failed");
        }
    }

    /**
     * Verifies that a key is configured only as a previous key and can therefore be
     * considered for retirement. The caller must still run the outbox usage check
     * and coordinate it with all writers and delivery workers; this is not a lock
     * against concurrent creation or delivery.
     */
    public void validateConfiguredPreviousKey(String keyId) {
        String validatedKeyId = validateKeyId(keyId);
        AesGcmKeyRing keyRing = keyRing();
        if (keyRing.activeKeyId().equals(validatedKeyId)) {
            throw new IllegalArgumentException("Active invitation encryption key cannot be retired");
        }
        if (!keyRing.containsKeyId(validatedKeyId)) {
            throw new IllegalArgumentException("Invitation encryption key ID is not configured");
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
                    properties.getActiveKeyId(),
                    properties.getActiveKeyBase64(),
                    properties.getPreviousKeys(),
                    secureRandom
            );
        } catch (RuntimeException exception) {
            throw new IllegalStateException("Invitation token encryption configuration is invalid");
        }
    }

    private static String validateKeyId(String keyId) {
        if (!AesGcmKeyRing.isValidKeyId(keyId)) {
            throw new IllegalArgumentException("Invitation encryption key ID is invalid");
        }
        return keyId;
    }

    private static byte[] additionalData(InvitationEncryptionContext context) {
        return (AAD_CONTEXT + ":" + context.outboxId() + ":" + context.invitationId())
                .getBytes(StandardCharsets.UTF_8);
    }

    public static final class EncryptedInvitationToken {

        private final InvitationEncryptionContext context;
        private final String keyId;
        private final byte[] nonce;
        private final byte[] ciphertext;

        private EncryptedInvitationToken(
                InvitationEncryptionContext context,
                String keyId,
                byte[] nonce,
                byte[] ciphertext
        ) {
            this.context = Objects.requireNonNull(context, "Encryption context must not be null");
            this.keyId = Objects.requireNonNull(keyId, "Key ID must not be null");
            this.nonce = Objects.requireNonNull(nonce, "Nonce must not be null").clone();
            this.ciphertext = Objects.requireNonNull(ciphertext, "Ciphertext must not be null").clone();
        }

        public InvitationEncryptionContext context() {
            return context;
        }

        public String keyId() {
            return keyId;
        }

        public byte[] nonce() {
            return nonce.clone();
        }

        public byte[] ciphertext() {
            return ciphertext.clone();
        }

        @Override
        public String toString() {
            return "EncryptedInvitationToken[context=<redacted>, keyId=<redacted>, nonce=<redacted>, ciphertext=<redacted>]";
        }
    }
}

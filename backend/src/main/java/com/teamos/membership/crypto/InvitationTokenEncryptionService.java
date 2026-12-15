package com.teamos.membership.crypto;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

@Component
public class InvitationTokenEncryptionService {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String AES_ALGORITHM = "AES";
    private static final String AAD_CONTEXT = "teamos:organization-invitation-email-outbox:v1";
    private static final int AES_KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int TAG_BYTES = TAG_BITS / Byte.SIZE;
    private static final Pattern KEY_ID_PATTERN = Pattern.compile("[A-Za-z0-9._-]{1,100}");

    private final InvitationEncryptionProperties properties;
    private final SecureRandom secureRandom;
    private volatile KeyRing cachedKeyRing;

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
        KeyRing keyRing = keyRing();
        byte[] nonce = new byte[NONCE_BYTES];
        secureRandom.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(
                    Cipher.ENCRYPT_MODE,
                    new SecretKeySpec(keyRing.activeKey(), AES_ALGORITHM),
                    new GCMParameterSpec(TAG_BITS, nonce)
            );
            cipher.updateAAD(additionalData(context));
            return new EncryptedInvitationToken(
                    context,
                    keyRing.activeKeyId(),
                    nonce,
                    cipher.doFinal(rawToken.getBytes(StandardCharsets.UTF_8))
            );
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Invitation token encryption failed");
        }
    }

    public String decrypt(
            InvitationEncryptionContext context,
            String keyId,
            byte[] nonce,
            byte[] ciphertext
    ) {
        Objects.requireNonNull(context, "Encryption context must not be null");
        validateEncryptedPayload(keyId, nonce, ciphertext);
        byte[] key = keyRing().keyFor(keyId);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(
                    Cipher.DECRYPT_MODE,
                    new SecretKeySpec(key, AES_ALGORITHM),
                    new GCMParameterSpec(TAG_BITS, nonce)
            );
            cipher.updateAAD(additionalData(context));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException exception) {
            throw new IllegalArgumentException("Encrypted invitation token is invalid");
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
        KeyRing keyRing = keyRing();
        if (keyRing.activeKeyId().equals(validatedKeyId)) {
            throw new IllegalArgumentException("Active invitation encryption key cannot be retired");
        }
        if (!keyRing.containsKeyId(validatedKeyId)) {
            throw new IllegalArgumentException("Invitation encryption key ID is not configured");
        }
    }

    private KeyRing keyRing() {
        KeyRing current = cachedKeyRing;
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

    private KeyRing loadKeyRing() {
        try {
            String activeKeyId = validateKeyId(properties.getActiveKeyId());
            byte[] activeKey = decodeKey(properties.getActiveKeyBase64());
            Map<String, byte[]> keys = new LinkedHashMap<>();
            keys.put(activeKeyId, activeKey);

            for (Map.Entry<String, String> previousKey : properties.getPreviousKeys().entrySet()) {
                String previousKeyId = validateKeyId(previousKey.getKey());
                if (keys.containsKey(previousKeyId)) {
                    throw new IllegalArgumentException();
                }
                keys.put(previousKeyId, decodeKey(previousKey.getValue()));
            }
            return new KeyRing(activeKeyId, activeKey, keys);
        } catch (RuntimeException exception) {
            throw new IllegalStateException("Invitation token encryption configuration is invalid");
        }
    }

    private static String validateKeyId(String keyId) {
        if (keyId == null || !KEY_ID_PATTERN.matcher(keyId).matches()) {
            throw new IllegalArgumentException("Invitation encryption key ID is invalid");
        }
        return keyId;
    }

    private static byte[] decodeKey(String encodedKey) {
        if (encodedKey == null || encodedKey.isBlank()) {
            throw new IllegalArgumentException();
        }
        byte[] key = Base64.getDecoder().decode(encodedKey);
        if (key.length != AES_KEY_BYTES) {
            throw new IllegalArgumentException();
        }
        return key;
    }

    private static void validateEncryptedPayload(String keyId, byte[] nonce, byte[] ciphertext) {
        if (keyId == null
                || !KEY_ID_PATTERN.matcher(keyId).matches()
                || nonce == null
                || nonce.length != NONCE_BYTES
                || ciphertext == null
                || ciphertext.length < TAG_BYTES) {
            throw new IllegalArgumentException("Encrypted invitation token is invalid");
        }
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

    private record KeyRing(String activeKeyId, byte[] activeKey, Map<String, byte[]> keys) {
        private KeyRing {
            activeKey = activeKey.clone();
            Map<String, byte[]> copiedKeys = new LinkedHashMap<>();
            keys.forEach((keyId, key) -> copiedKeys.put(keyId, key.clone()));
            keys = Map.copyOf(copiedKeys);
        }

        public byte[] activeKey() {
            return activeKey.clone();
        }

        private byte[] keyFor(String keyId) {
            byte[] key = keys.get(keyId);
            if (key == null) {
                throw new IllegalArgumentException("Encrypted invitation token is invalid");
            }
            return key.clone();
        }

        private boolean containsKeyId(String keyId) {
            return keys.containsKey(keyId);
        }
    }
}

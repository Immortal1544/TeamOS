package com.teamos.common.crypto;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * AES-256-GCM over an immutable key ring: new payloads use the active key, and previous keys
 * remain available for decryption. Every operation takes explicit additional authenticated
 * data, which each caller must make unique to its purpose and record.
 */
public final class AesGcmKeyRing {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String AES_ALGORITHM = "AES";
    private static final String INVALID_PAYLOAD = "Encrypted payload is invalid";
    private static final int AES_KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int TAG_BYTES = TAG_BITS / Byte.SIZE;
    private static final Pattern KEY_ID_PATTERN = Pattern.compile("[A-Za-z0-9._-]{1,100}");

    private final String activeKeyId;
    private final Map<String, byte[]> keys;
    private final SecureRandom secureRandom;
    private final CipherFactory cipherFactory;

    /** Throws {@link IllegalArgumentException} for any invalid key ID or key. */
    public AesGcmKeyRing(
            String activeKeyId,
            String activeKeyBase64,
            Map<String, String> previousKeys,
            SecureRandom secureRandom
    ) {
        this(activeKeyId, activeKeyBase64, previousKeys, secureRandom,
                () -> Cipher.getInstance(TRANSFORMATION));
    }

    /** Lets tests simulate a failing provider without changing the JVM's security providers. */
    AesGcmKeyRing(
            String activeKeyId,
            String activeKeyBase64,
            Map<String, String> previousKeys,
            SecureRandom secureRandom,
            CipherFactory cipherFactory
    ) {
        this.cipherFactory = Objects.requireNonNull(cipherFactory, "Cipher factory must not be null");
        this.activeKeyId = requireValidKeyId(activeKeyId);
        this.secureRandom = Objects.requireNonNull(secureRandom, "SecureRandom must not be null");
        Map<String, byte[]> loadedKeys = new LinkedHashMap<>();
        loadedKeys.put(activeKeyId, decodeKey(activeKeyBase64));
        for (Map.Entry<String, String> previousKey : previousKeys.entrySet()) {
            String previousKeyId = requireValidKeyId(previousKey.getKey());
            if (loadedKeys.containsKey(previousKeyId)) {
                throw new IllegalArgumentException("Encryption key ID is configured twice");
            }
            loadedKeys.put(previousKeyId, decodeKey(previousKey.getValue()));
        }
        this.keys = Map.copyOf(loadedKeys);
    }

    public static boolean isValidKeyId(String keyId) {
        return keyId != null && KEY_ID_PATTERN.matcher(keyId).matches();
    }

    /** Shape check that needs no key, so a caller can reject a corrupt record before loading one. */
    public static boolean isWellFormedPayload(String keyId, byte[] nonce, byte[] ciphertext) {
        return isValidKeyId(keyId)
                && nonce != null
                && nonce.length == NONCE_BYTES
                && ciphertext != null
                && ciphertext.length >= TAG_BYTES;
    }

    public String activeKeyId() {
        return activeKeyId;
    }

    public boolean containsKeyId(String keyId) {
        return keys.containsKey(keyId);
    }

    public Sealed encrypt(byte[] plaintext, byte[] additionalData) {
        Objects.requireNonNull(plaintext, "Plaintext must not be null");
        Objects.requireNonNull(additionalData, "Additional data must not be null");
        byte[] nonce = new byte[NONCE_BYTES];
        secureRandom.nextBytes(nonce);
        try {
            Cipher cipher = cipher(Cipher.ENCRYPT_MODE, keys.get(activeKeyId), nonce, additionalData);
            return new Sealed(activeKeyId, nonce, cipher.doFinal(plaintext));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Encryption failed");
        }
    }

    /**
     * @throws UnknownEncryptionKeyException when {@code keyId} is well formed but not configured
     * @throws EncryptedPayloadIntegrityException when the payload is malformed or not authentic
     * @throws IllegalStateException when the cryptographic provider fails for any other reason,
     *         which says nothing about whether the payload is intact
     */
    public byte[] decrypt(String keyId, byte[] nonce, byte[] ciphertext, byte[] additionalData) {
        Objects.requireNonNull(additionalData, "Additional data must not be null");
        if (!isWellFormedPayload(keyId, nonce, ciphertext)) {
            throw new EncryptedPayloadIntegrityException(INVALID_PAYLOAD);
        }
        byte[] key = keys.get(keyId);
        if (key == null) {
            throw new UnknownEncryptionKeyException(INVALID_PAYLOAD);
        }
        try {
            return cipher(Cipher.DECRYPT_MODE, key, nonce, additionalData).doFinal(ciphertext);
        } catch (AEADBadTagException exception) {
            throw new EncryptedPayloadIntegrityException(INVALID_PAYLOAD);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Decryption failed");
        }
    }

    private Cipher cipher(int mode, byte[] key, byte[] nonce, byte[] additionalData)
            throws GeneralSecurityException {
        Cipher cipher = cipherFactory.create();
        cipher.init(mode, new SecretKeySpec(key, AES_ALGORITHM), new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(additionalData);
        return cipher;
    }

    private static String requireValidKeyId(String keyId) {
        if (!isValidKeyId(keyId)) {
            throw new IllegalArgumentException("Encryption key ID is invalid");
        }
        return keyId;
    }

    private static byte[] decodeKey(String encodedKey) {
        if (encodedKey == null || encodedKey.isBlank()) {
            throw new IllegalArgumentException("Encryption key is missing");
        }
        byte[] key;
        try {
            key = Base64.getDecoder().decode(encodedKey);
        } catch (IllegalArgumentException exception) {
            // No cause: decoder messages quote characters from the key.
            throw new IllegalArgumentException("Encryption key configuration is invalid");
        }
        if (key.length != AES_KEY_BYTES) {
            throw new IllegalArgumentException("Encryption key must be 32 bytes");
        }
        return key;
    }

    @Override
    public String toString() {
        return "AesGcmKeyRing[keys=<redacted>]";
    }

    @FunctionalInterface
    interface CipherFactory {
        Cipher create() throws GeneralSecurityException;
    }

    /** Result of one encryption. Arrays are copied on the way in and out. */
    public record Sealed(String keyId, byte[] nonce, byte[] ciphertext) {

        public Sealed {
            nonce = Objects.requireNonNull(nonce, "Nonce must not be null").clone();
            ciphertext = Objects.requireNonNull(ciphertext, "Ciphertext must not be null").clone();
        }

        @Override
        public byte[] nonce() {
            return nonce.clone();
        }

        @Override
        public byte[] ciphertext() {
            return ciphertext.clone();
        }

        @Override
        public String toString() {
            return "Sealed[<redacted>]";
        }
    }
}

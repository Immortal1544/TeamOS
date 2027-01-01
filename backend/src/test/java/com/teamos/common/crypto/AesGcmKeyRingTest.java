package com.teamos.common.crypto;

import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.IllegalBlockSizeException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AesGcmKeyRingTest {

    private static final byte[] PLAINTEXT = bytes("sensitive-value");
    private static final byte[] CONTEXT = bytes("purpose-a:record-1");

    @Test
    void roundTripsUnderTheSameContext() {
        AesGcmKeyRing keyRing = keyRing("key-v1", 1);
        AesGcmKeyRing.Sealed sealed = keyRing.encrypt(PLAINTEXT, CONTEXT);

        assertArrayEquals(PLAINTEXT, decrypt(keyRing, sealed, CONTEXT));
    }

    @Test
    void anotherPurposeOrRecordCannotDecrypt() {
        AesGcmKeyRing keyRing = keyRing("key-v1", 1);
        AesGcmKeyRing.Sealed sealed = keyRing.encrypt(PLAINTEXT, CONTEXT);

        assertThrows(EncryptedPayloadIntegrityException.class,
                () -> decrypt(keyRing, sealed, bytes("purpose-b:record-1")));
        assertThrows(EncryptedPayloadIntegrityException.class,
                () -> decrypt(keyRing, sealed, bytes("purpose-a:record-2")));
    }

    @Test
    void unconfiguredKeyIsReportedSeparatelyFromDamagedData() {
        AesGcmKeyRing keyRing = keyRing("key-v1", 1);
        AesGcmKeyRing.Sealed sealed = keyRing.encrypt(PLAINTEXT, CONTEXT);
        byte[] tampered = sealed.ciphertext();
        tampered[0] ^= 0x01;

        assertThrows(UnknownEncryptionKeyException.class,
                () -> keyRing("key-v2", 1).decrypt(
                        sealed.keyId(), sealed.nonce(), sealed.ciphertext(), CONTEXT));
        assertThrows(EncryptedPayloadIntegrityException.class,
                () -> keyRing.decrypt(sealed.keyId(), sealed.nonce(), tampered, CONTEXT));
        // Same key ID with different material is indistinguishable from tampering.
        assertThrows(EncryptedPayloadIntegrityException.class,
                () -> decrypt(keyRing("key-v1", 2), sealed, CONTEXT));
    }

    @Test
    void malformedPayloadIsAnIntegrityFailure() {
        AesGcmKeyRing keyRing = keyRing("key-v1", 1);

        assertThrows(EncryptedPayloadIntegrityException.class,
                () -> keyRing.decrypt("not a key id", new byte[12], new byte[16], CONTEXT));
        assertThrows(EncryptedPayloadIntegrityException.class,
                () -> keyRing.decrypt("key-v1", new byte[11], new byte[16], CONTEXT));
        assertThrows(EncryptedPayloadIntegrityException.class,
                () -> keyRing.decrypt("key-v1", new byte[12], new byte[15], CONTEXT));
    }

    @Test
    void resultsAreCopiedAndRedacted() {
        AesGcmKeyRing keyRing = keyRing("key-v1", 1);
        AesGcmKeyRing.Sealed sealed = keyRing.encrypt(PLAINTEXT, CONTEXT);
        byte[] copy = sealed.ciphertext();
        copy[0] ^= 0x01;

        assertArrayEquals(PLAINTEXT, decrypt(keyRing, sealed, CONTEXT));
        assertFalse(sealed.toString().contains("key-v1"));
        assertFalse(keyRing.toString().contains("key-v1"));
    }

    @Test
    void previousKeyStillDecryptsAfterRotationWhileNewDataUsesTheActiveKey() {
        AesGcmKeyRing.Sealed old = keyRing("key-v1", 1).encrypt(PLAINTEXT, CONTEXT);
        AesGcmKeyRing rotated = new AesGcmKeyRing(
                "key-v2", key(2), Map.of("key-v1", key(1)), new SecureRandom());

        assertArrayEquals(PLAINTEXT, decrypt(rotated, old, CONTEXT));
        assertEquals("key-v2", rotated.encrypt(PLAINTEXT, CONTEXT).keyId());
    }

    @Test
    void missingActiveKeyIsRejected() {
        assertRejected(null, key(1), Map.of());
        assertRejected("key-v1", null, Map.of());
        assertRejected("key-v1", "  ", Map.of());
    }

    @Test
    void keysOfTheWrongLengthOrEncodingAreRejected() {
        for (String invalid : new String[] {encoded(16), encoded(31), encoded(33), "not-base64!"}) {
            assertRejected("key-v1", invalid, Map.of());
            assertRejected("key-v2", key(2), Map.of("key-v1", invalid));
        }
    }

    @Test
    void malformedBase64KeyIsReportedWithoutKeyMaterialOrDecoderDetail() {
        String malformed = "secret-key-material!";

        IllegalArgumentException active = assertThrows(IllegalArgumentException.class,
                () -> new AesGcmKeyRing("key-v1", malformed, Map.of(), new SecureRandom()));
        IllegalArgumentException previous = assertThrows(IllegalArgumentException.class,
                () -> new AesGcmKeyRing(
                        "key-v2", key(2), Map.of("key-v1", malformed), new SecureRandom()));

        for (IllegalArgumentException exception : new IllegalArgumentException[] {active, previous}) {
            assertEquals("Encryption key configuration is invalid", exception.getMessage());
            assertNull(exception.getCause());
        }
    }

    @Test
    void sealedResultRejectsMissingArraysWithAClearMessage() {
        NullPointerException nonce = assertThrows(NullPointerException.class,
                () -> new AesGcmKeyRing.Sealed("key-v1", null, new byte[16]));
        NullPointerException ciphertext = assertThrows(NullPointerException.class,
                () -> new AesGcmKeyRing.Sealed("key-v1", new byte[12], null));

        assertEquals("Nonce must not be null", nonce.getMessage());
        assertEquals("Ciphertext must not be null", ciphertext.getMessage());
    }

    @Test
    void invalidKeyIdsAreRejected() {
        for (String invalid : new String[] {"", "has space", "slash/id", "k".repeat(101)}) {
            assertRejected(invalid, key(1), Map.of());
            assertRejected("key-v2", key(2), Map.of(invalid, key(1)));
        }
    }

    @Test
    void previousKeyReusingTheActiveKeyIdIsRejected() {
        assertRejected("key-v1", key(1), Map.of("key-v1", key(2)));
    }

    @Test
    void providerFailuresAreNotReportedAsDamagedData() throws GeneralSecurityException {
        AesGcmKeyRing.Sealed sealed = keyRing("key-v1", 1).encrypt(PLAINTEXT, CONTEXT);

        AesGcmKeyRing unavailable = keyRingWithCipher(() -> {
            throw new NoSuchAlgorithmException("no provider");
        });
        assertThrows(IllegalStateException.class,
                () -> decrypt(unavailable, sealed, CONTEXT));
        assertThrows(IllegalStateException.class,
                () -> unavailable.encrypt(PLAINTEXT, CONTEXT));

        Cipher broken = mock(Cipher.class);
        when(broken.doFinal(any(byte[].class))).thenThrow(new IllegalBlockSizeException("provider"));
        assertThrows(IllegalStateException.class,
                () -> decrypt(keyRingWithCipher(() -> broken), sealed, CONTEXT));
    }

    private static AesGcmKeyRing keyRingWithCipher(AesGcmKeyRing.CipherFactory cipherFactory) {
        return new AesGcmKeyRing("key-v1", key(1), Map.of(), new SecureRandom(), cipherFactory);
    }

    private static void assertRejected(
            String activeKeyId,
            String activeKey,
            Map<String, String> previousKeys
    ) {
        assertThrows(IllegalArgumentException.class,
                () -> new AesGcmKeyRing(activeKeyId, activeKey, previousKeys, new SecureRandom()));
    }

    private static String key(int fill) {
        byte[] key = new byte[32];
        java.util.Arrays.fill(key, (byte) fill);
        return Base64.getEncoder().encodeToString(key);
    }

    private static String encoded(int length) {
        return Base64.getEncoder().encodeToString(new byte[length]);
    }

    private static byte[] decrypt(
            AesGcmKeyRing keyRing,
            AesGcmKeyRing.Sealed sealed,
            byte[] context
    ) {
        return keyRing.decrypt(sealed.keyId(), sealed.nonce(), sealed.ciphertext(), context);
    }

    private static AesGcmKeyRing keyRing(String keyId, int fill) {
        return new AesGcmKeyRing(keyId, key(fill), Map.of(), new SecureRandom());
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}

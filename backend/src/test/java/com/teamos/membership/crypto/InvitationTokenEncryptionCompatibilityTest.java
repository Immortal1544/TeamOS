package com.teamos.membership.crypto;

import com.teamos.common.crypto.EncryptedPayloadIntegrityException;
import com.teamos.common.crypto.UnknownEncryptionKeyException;
import com.teamos.membership.crypto.InvitationTokenEncryptionService.EncryptedInvitationToken;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Pins the stored ciphertext format of invitation tokens. The vector was recorded against the
 * original implementation. If this test fails, existing invitation outbox rows can no longer be
 * decrypted: fix the implementation, never the expected values.
 */
class InvitationTokenEncryptionCompatibilityTest {

    private static final InvitationEncryptionContext CONTEXT = new InvitationEncryptionContext(
            UUID.fromString("e8a41737-318f-4cee-8735-b384fb1b3101"),
            UUID.fromString("e8a41737-318f-4cee-8735-b384fb1b3102")
    );
    private static final String RAW_TOKEN = "a-sensitive-invitation-token-value";
    private static final String KEY_BASE64 = "BwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyAhIiMkJSY=";
    private static final byte[] NONCE = Base64.getDecoder().decode("ZWZnaGlqa2xtbm9w");
    private static final byte[] CIPHERTEXT = Base64.getDecoder().decode(
            "hOqEvxg8OEA7VifoVzL55a0drfXlZlnY7UCfNbeafbHbOm31VFREwMX7yD/QSntCfis="
    );

    @Test
    void decryptsTheRecordedInvitationCiphertext() {
        assertEquals(RAW_TOKEN, service().decrypt(CONTEXT, "key-v1", NONCE, CIPHERTEXT));
    }

    @Test
    void encryptionWithTheRecordedNonceReproducesTheRecordedCiphertext() {
        EncryptedInvitationToken encrypted = service().encrypt(CONTEXT, RAW_TOKEN);

        assertEquals("key-v1", encrypted.keyId());
        assertArrayEquals(NONCE, encrypted.nonce());
        assertArrayEquals(CIPHERTEXT, encrypted.ciphertext());
    }

    @Test
    void invitationDecryptReportsUnknownKeyAndDamagedDataSeparately() {
        byte[] tampered = CIPHERTEXT.clone();
        tampered[0] ^= 0x01;

        assertThrows(UnknownEncryptionKeyException.class,
                () -> service().decrypt(CONTEXT, "key-v0", NONCE, CIPHERTEXT));
        assertThrows(EncryptedPayloadIntegrityException.class,
                () -> service().decrypt(CONTEXT, "key-v1", NONCE, tampered));
        assertThrows(EncryptedPayloadIntegrityException.class,
                () -> service().decrypt(CONTEXT, null, NONCE, CIPHERTEXT));
    }

    private static InvitationTokenEncryptionService service() {
        InvitationEncryptionProperties properties = new InvitationEncryptionProperties();
        properties.setActiveKeyId("key-v1");
        properties.setActiveKeyBase64(KEY_BASE64);
        return new InvitationTokenEncryptionService(properties, new SecureRandom() {
            @Override
            public void nextBytes(byte[] bytes) {
                System.arraycopy(NONCE, 0, bytes, 0, bytes.length);
            }
        });
    }
}

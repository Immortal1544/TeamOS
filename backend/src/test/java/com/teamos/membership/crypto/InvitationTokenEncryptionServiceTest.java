package com.teamos.membership.crypto;

import com.teamos.membership.crypto.InvitationTokenEncryptionService.EncryptedInvitationToken;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InvitationTokenEncryptionServiceTest {

    private static final UUID OUTBOX_ID = UUID.fromString("e8a41737-318f-4cee-8735-b384fb1b3101");
    private static final UUID INVITATION_ID = UUID.fromString("e8a41737-318f-4cee-8735-b384fb1b3102");
    private static final String RAW_TOKEN = "a-sensitive-invitation-token-value";
    private static final byte[] KEY_V1 = keyBytes(7);
    private static final byte[] KEY_V2 = keyBytes(23);
    private static final InvitationEncryptionContext CONTEXT =
            new InvitationEncryptionContext(OUTBOX_ID, INVITATION_ID);

    @Test
    void encryptsAndDecryptsWithActiveKey() {
        InvitationTokenEncryptionService encryptionService = service("key-v1", KEY_V1);
        EncryptedInvitationToken encrypted = encryptionService.encrypt(CONTEXT, RAW_TOKEN);

        assertEquals("key-v1", encrypted.keyId());
        assertEquals(
                RAW_TOKEN,
                encryptionService.decrypt(
                        CONTEXT,
                        encrypted.keyId(),
                        encrypted.nonce(),
                        encrypted.ciphertext()
                )
        );
        assertFalse(new String(encrypted.ciphertext(), StandardCharsets.UTF_8).contains(RAW_TOKEN));
    }

    @Test
    void repeatedEncryptionUsesDifferentNoncesAndCiphertexts() {
        InvitationTokenEncryptionService encryptionService = service("key-v1", KEY_V1);

        EncryptedInvitationToken first = encryptionService.encrypt(CONTEXT, RAW_TOKEN);
        EncryptedInvitationToken second = encryptionService.encrypt(CONTEXT, RAW_TOKEN);

        assertFalse(Arrays.equals(first.nonce(), second.nonce()));
        assertFalse(Arrays.equals(first.ciphertext(), second.ciphertext()));
    }

    @Test
    void tamperedCiphertextIsRejected() {
        InvitationTokenEncryptionService encryptionService = service("key-v1", KEY_V1);
        EncryptedInvitationToken encrypted = encryptionService.encrypt(CONTEXT, RAW_TOKEN);
        byte[] tamperedCiphertext = encrypted.ciphertext();
        tamperedCiphertext[0] ^= 0x01;

        assertThrows(
                IllegalArgumentException.class,
                () -> encryptionService.decrypt(
                        CONTEXT,
                        encrypted.keyId(),
                        encrypted.nonce(),
                        tamperedCiphertext
                )
        );
    }

    @Test
    void changingEitherContextIdentifierFailsAuthentication() {
        InvitationTokenEncryptionService encryptionService = service("key-v1", KEY_V1);
        EncryptedInvitationToken encrypted = encryptionService.encrypt(CONTEXT, RAW_TOKEN);

        assertThrows(
                IllegalArgumentException.class,
                () -> encryptionService.decrypt(
                        new InvitationEncryptionContext(UUID.randomUUID(), INVITATION_ID),
                        encrypted.keyId(),
                        encrypted.nonce(),
                        encrypted.ciphertext()
                )
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> encryptionService.decrypt(
                        new InvitationEncryptionContext(OUTBOX_ID, UUID.randomUUID()),
                        encrypted.keyId(),
                        encrypted.nonce(),
                        encrypted.ciphertext()
                )
        );
    }

    @Test
    void wrongKeyIsRejected() {
        InvitationTokenEncryptionService encryptor = service("key-v1", KEY_V1);
        EncryptedInvitationToken encrypted = encryptor.encrypt(CONTEXT, RAW_TOKEN);
        InvitationTokenEncryptionService wrongKeyDecryptor = service("key-v1", KEY_V2);

        assertThrows(
                IllegalArgumentException.class,
                () -> wrongKeyDecryptor.decrypt(
                        CONTEXT,
                        encrypted.keyId(),
                        encrypted.nonce(),
                        encrypted.ciphertext()
                )
        );
    }

    @Test
    void unknownKeyIdIsRejected() {
        InvitationTokenEncryptionService encryptionService = service("key-v1", KEY_V1);
        EncryptedInvitationToken encrypted = encryptionService.encrypt(CONTEXT, RAW_TOKEN);

        assertThrows(
                IllegalArgumentException.class,
                () -> encryptionService.decrypt(
                        CONTEXT,
                        "unknown-key",
                        encrypted.nonce(),
                        encrypted.ciphertext()
                )
        );
    }

    @Test
    void malformedNonceAndCiphertextAreRejected() {
        InvitationTokenEncryptionService encryptionService = service("key-v1", KEY_V1);

        assertThrows(
                IllegalArgumentException.class,
                () -> encryptionService.decrypt(
                        CONTEXT,
                        "key-v1",
                        new byte[11],
                        new byte[16]
                )
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> encryptionService.decrypt(
                        CONTEXT,
                        "key-v1",
                        new byte[12],
                        new byte[15]
                )
        );
    }

    @Test
    void activeKeyIsSelectedAndPreviousKeysRemainAvailableForDecryption() {
        InvitationTokenEncryptionService oldEncryptor = service("key-v1", KEY_V1);
        EncryptedInvitationToken encryptedWithOldKey = oldEncryptor.encrypt(CONTEXT, RAW_TOKEN);

        InvitationEncryptionProperties rotatedProperties = properties("key-v2", KEY_V2);
        rotatedProperties.setPreviousKeys(Map.of("key-v1", Base64.getEncoder().encodeToString(KEY_V1)));
        InvitationTokenEncryptionService rotatedService =
                new InvitationTokenEncryptionService(rotatedProperties);
        EncryptedInvitationToken encryptedWithActiveKey = rotatedService.encrypt(
                new InvitationEncryptionContext(OUTBOX_ID, UUID.randomUUID()),
                RAW_TOKEN
        );

        assertEquals("key-v2", encryptedWithActiveKey.keyId());
        assertEquals(
                RAW_TOKEN,
                rotatedService.decrypt(
                        CONTEXT,
                        encryptedWithOldKey.keyId(),
                        encryptedWithOldKey.nonce(),
                        encryptedWithOldKey.ciphertext()
                )
        );
        assertNotEquals(encryptedWithOldKey.keyId(), encryptedWithActiveKey.keyId());
    }

    @Test
    void missingOrInvalidEncryptionConfigurationFailsClosed() {
        assertThrows(
                IllegalStateException.class,
                () -> new InvitationTokenEncryptionService(new InvitationEncryptionProperties())
                        .encrypt(CONTEXT, RAW_TOKEN)
        );

        InvitationEncryptionProperties invalidBase64 = new InvitationEncryptionProperties();
        invalidBase64.setActiveKeyId("key-v1");
        invalidBase64.setActiveKeyBase64("not-base64!");
        assertThrows(
                IllegalStateException.class,
                () -> new InvitationTokenEncryptionService(invalidBase64)
                        .encrypt(CONTEXT, RAW_TOKEN)
        );

        InvitationEncryptionProperties invalidLength = new InvitationEncryptionProperties();
        invalidLength.setActiveKeyId("key-v1");
        invalidLength.setActiveKeyBase64(Base64.getEncoder().encodeToString(new byte[16]));
        assertThrows(
                IllegalStateException.class,
                () -> new InvitationTokenEncryptionService(invalidLength)
                        .encrypt(CONTEXT, RAW_TOKEN)
        );
    }

    @Test
    void encryptedValueDoesNotRevealNonceOrCiphertextInToString() {
        EncryptedInvitationToken encrypted = service("key-v1", KEY_V1).encrypt(CONTEXT, RAW_TOKEN);
        String rendered = encrypted.toString();

        assertTrue(rendered.contains("<redacted>"));
        assertFalse(rendered.contains(RAW_TOKEN));
        assertFalse(rendered.contains(Base64.getEncoder().encodeToString(encrypted.ciphertext())));
    }

    @Test
    void encryptedTokenHasNoPublicConstructorOrFactory() {
        assertEquals(0, EncryptedInvitationToken.class.getConstructors().length);
        assertTrue(Arrays.stream(EncryptedInvitationToken.class.getDeclaredConstructors())
                .allMatch(constructor -> Modifier.isPrivate(constructor.getModifiers())));
        assertFalse(Arrays.stream(EncryptedInvitationToken.class.getMethods())
                .anyMatch(method -> Modifier.isStatic(method.getModifiers())
                        && method.getReturnType() == EncryptedInvitationToken.class));
    }

    private static InvitationTokenEncryptionService service(String keyId, byte[] key) {
        return new InvitationTokenEncryptionService(properties(keyId, key));
    }

    private static InvitationEncryptionProperties properties(String keyId, byte[] key) {
        InvitationEncryptionProperties properties = new InvitationEncryptionProperties();
        properties.setActiveKeyId(keyId);
        properties.setActiveKeyBase64(Base64.getEncoder().encodeToString(key));
        return properties;
    }

    private static byte[] keyBytes(int start) {
        byte[] key = new byte[32];
        for (int index = 0; index < key.length; index++) {
            key[index] = (byte) (start + index);
        }
        return key;
    }
}

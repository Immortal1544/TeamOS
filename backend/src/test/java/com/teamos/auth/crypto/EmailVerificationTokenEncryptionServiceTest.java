package com.teamos.auth.crypto;

import com.teamos.auth.config.EmailVerificationProperties;
import com.teamos.common.crypto.AesGcmKeyRing;
import com.teamos.common.crypto.EncryptedPayloadIntegrityException;
import com.teamos.common.crypto.UnknownEncryptionKeyException;
import com.teamos.membership.crypto.InvitationEncryptionContext;
import com.teamos.membership.crypto.InvitationEncryptionProperties;
import com.teamos.membership.crypto.InvitationTokenEncryptionService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EmailVerificationTokenEncryptionServiceTest {

    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String OTHER_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes());
    private static final String RAW_TOKEN = "raw-verification-token";

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(EncryptionConfiguration.class);

    @Test
    void encryptedTokenDecryptsOnlyForTheSameRecordAndUser() {
        EmailVerificationTokenEncryptionService service = service(true, keys("v1", KEY));
        UUID verificationId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        AesGcmKeyRing.Sealed sealed = service.encrypt(verificationId, userId, RAW_TOKEN);

        assertEquals("v1", sealed.keyId());
        assertEquals(RAW_TOKEN, decrypt(service, verificationId, userId, sealed));
        assertThrows(EncryptedPayloadIntegrityException.class,
                () -> decrypt(service, UUID.randomUUID(), userId, sealed));
        assertThrows(EncryptedPayloadIntegrityException.class,
                () -> decrypt(service, verificationId, UUID.randomUUID(), sealed));
    }

    @Test
    void additionalDataSeparatesVerificationFromInvitationPayloads() {
        InvitationEncryptionProperties properties = keys("v1", KEY);
        EmailVerificationTokenEncryptionService verification = service(true, properties);
        InvitationTokenEncryptionService invitation = new InvitationTokenEncryptionService(properties);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        InvitationTokenEncryptionService.EncryptedInvitationToken invitationToken =
                invitation.encrypt(new InvitationEncryptionContext(first, second), RAW_TOKEN);

        assertThrows(EncryptedPayloadIntegrityException.class, () -> verification.decrypt(
                first,
                second,
                invitationToken.keyId(),
                invitationToken.nonce(),
                invitationToken.ciphertext()
        ));
    }

    @Test
    void rowsIssuedEarlierStayDecryptableAfterIssuanceIsDisabledAndTheKeyIsRotated() {
        UUID verificationId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        AesGcmKeyRing.Sealed sealed = service(true, keys("v1", KEY))
                .encrypt(verificationId, userId, RAW_TOKEN);
        InvitationEncryptionProperties rotated = keys("v2", OTHER_KEY);
        rotated.setPreviousKeys(Map.of("v1", KEY));

        assertEquals(RAW_TOKEN,
                decrypt(service(false, rotated), verificationId, userId, sealed));
        assertThrows(UnknownEncryptionKeyException.class, () -> decrypt(
                service(false, keys("v2", OTHER_KEY)), verificationId, userId, sealed));
    }

    @Test
    void enabledIssuanceStopsStartupWhenKeysAreMissing() {
        contextRunner.withPropertyValues("teamos.email-verification.enabled=true")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .rootCause()
                        .hasMessage("Email verification encryption configuration is invalid"));
    }

    @Test
    void enabledIssuanceStopsStartupWhenAKeyIsInvalid() {
        for (String invalid : new String[] {"not base64!", "c2hvcnQ="}) {
            contextRunner.withPropertyValues(
                            "teamos.email-verification.enabled=true",
                            "teamos.invitations.encryption.active-key-id=v1",
                            "teamos.invitations.encryption.active-key-base64=" + invalid)
                    .run(context -> assertThat(context).hasFailed().getFailure()
                            .hasStackTraceContaining(
                                    "Email verification encryption configuration is invalid"));
        }
    }

    @Test
    void enabledIssuanceStartsWithValidKeys() {
        contextRunner.withPropertyValues(
                        "teamos.email-verification.enabled=true",
                        "teamos.invitations.encryption.active-key-id=v1",
                        "teamos.invitations.encryption.active-key-base64=" + KEY)
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void disabledIssuanceStartsWithoutKeysAndFailsOnlyWhenUsed() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            EmailVerificationTokenEncryptionService service =
                    context.getBean(EmailVerificationTokenEncryptionService.class);
            assertThrows(IllegalStateException.class,
                    () -> service.encrypt(UUID.randomUUID(), UUID.randomUUID(), RAW_TOKEN));
        });
    }

    private static String decrypt(
            EmailVerificationTokenEncryptionService service,
            UUID verificationId,
            UUID userId,
            AesGcmKeyRing.Sealed sealed
    ) {
        return service.decrypt(
                verificationId, userId, sealed.keyId(), sealed.nonce(), sealed.ciphertext());
    }

    private static InvitationEncryptionProperties keys(String keyId, String key) {
        InvitationEncryptionProperties properties = new InvitationEncryptionProperties();
        properties.setActiveKeyId(keyId);
        properties.setActiveKeyBase64(key);
        return properties;
    }

    private static EmailVerificationTokenEncryptionService service(
            boolean enabled,
            InvitationEncryptionProperties properties
    ) {
        EmailVerificationProperties verificationProperties = new EmailVerificationProperties();
        verificationProperties.setEnabled(enabled);
        return new EmailVerificationTokenEncryptionService(properties, verificationProperties);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({
            EmailVerificationProperties.class,
            InvitationEncryptionProperties.class
    })
    @Import(EmailVerificationTokenEncryptionService.class)
    static class EncryptionConfiguration {
    }
}

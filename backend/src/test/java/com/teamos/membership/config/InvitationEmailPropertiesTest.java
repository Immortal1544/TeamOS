package com.teamos.membership.config;

import com.teamos.membership.email.InvitationEmailDeliveryMode;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InvitationEmailPropertiesTest {

    private final ValidatorFactory validatorFactory =
            Validation.buildDefaultValidatorFactory();
    private final Validator validator = validatorFactory.getValidator();

    @AfterEach
    void closeValidatorFactory() {
        validatorFactory.close();
    }

    @Test
    void defaultsToDisabledWithWorkerOffAndNoProviderKey() {
        InvitationEmailProperties properties = new InvitationEmailProperties();

        assertTrue(validator.validate(properties).isEmpty());
        assertTrue(properties.getMode() == InvitationEmailDeliveryMode.DISABLED);
        assertFalse(properties.isWorkerEnabled());
        assertTrue(properties.getResendApiKey() == null);
    }

    @Test
    void testModeRequiresCompleteProviderConfigurationAndApprovedRecipient() {
        InvitationEmailProperties properties = configuredTestMode();
        assertTrue(validator.validate(properties).isEmpty());

        properties.setResendApiKey(null);
        assertFalse(validator.validate(properties).isEmpty());

        properties.setResendApiKey("test-key");
        properties.setApprovedTestRecipient("attacker@example.com");
        assertFalse(validator.validate(properties).isEmpty());
    }

    @Test
    void liveModeRequiresSeparateOptInAndAcceptanceFlow() {
        InvitationEmailProperties properties = configuredTestMode();
        properties.setMode(InvitationEmailDeliveryMode.RESEND_LIVE);
        properties.setApprovedTestRecipient(null);
        properties.setApplicationBaseUrl(java.net.URI.create("https://teams.example"));

        assertFalse(validator.validate(properties).isEmpty());

        properties.setLiveDeliveryOptIn(true);
        assertFalse(validator.validate(properties).isEmpty());

        properties.setAcceptanceFlowEnabled(true);
        assertTrue(validator.validate(properties).isEmpty());
    }

    @Test
    void invalidTimeoutAndInsecureLiveBaseUrlFailValidation() {
        InvitationEmailProperties properties = configuredTestMode();
        properties.setRequestTimeoutSeconds(100);
        properties.setLeaseDurationSeconds(120);
        assertFalse(validator.validate(properties).isEmpty());

        properties.setRequestTimeoutSeconds(10);
        properties.setLeaseDurationSeconds(120);
        properties.setMode(InvitationEmailDeliveryMode.RESEND_LIVE);
        properties.setApplicationBaseUrl(java.net.URI.create("http://localhost:5173"));
        properties.setLiveDeliveryOptIn(true);
        properties.setAcceptanceFlowEnabled(true);
        assertFalse(validator.validate(properties).isEmpty());
    }

    @Test
    void senderDisplayNameRejectsControlCharacters() {
        InvitationEmailProperties properties = configuredTestMode();
        properties.setSenderName("TeamOS\r\nBcc: attacker@example.com");

        assertFalse(validator.validate(properties).isEmpty());
    }

    private static InvitationEmailProperties configuredTestMode() {
        InvitationEmailProperties properties = new InvitationEmailProperties();
        properties.setMode(InvitationEmailDeliveryMode.RESEND_TEST);
        properties.setResendApiKey("test-key");
        properties.setSenderEmail("onboarding@resend.dev");
        properties.setSenderName("TeamOS Test");
        properties.setWorkerEnabled(true);
        return properties;
    }
}

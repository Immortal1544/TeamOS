
package com.teamos.membership.email;

import com.teamos.membership.config.InvitationEmailProperties;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InvitationEmailBuilderTest {

    @Test
    void buildsRepeatableEmailWithRoleExpiryAndAcceptanceAction() {
        InvitationEmailProperties properties = new InvitationEmailProperties();
        properties.setSenderEmail("invites@example.com");
        properties.setSenderName("TeamOS");
        properties.setApplicationBaseUrl(URI.create("https://teams.example"));

        InvitationEmailBuilder builder = new InvitationEmailBuilder(properties);

        InvitationEmailDeliveryData data = new InvitationEmailDeliveryData(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "member@example.com",
                Instant.parse("2026-12-16T12:00:00Z"),
                "key-v1",
                new byte[12],
                new byte[16]
        );

        ResendEmailRequest first = builder.build(
                data,
                "sensitive-token",
                "member@example.com"
        );

        ResendEmailRequest second = builder.build(
                data,
                "sensitive-token",
                "member@example.com"
        );

        assertEquals(first, second);
        assertEquals("member@example.com", first.to().getFirst());
        assertTrue(first.text().contains("MEMBER"));
        assertTrue(first.text().contains("2026-12-16T12:00:00Z"));

        // Invitation token must be in the URL fragment, not query parameters.
        assertTrue(first.text().contains(
                "/invitations/accept#token=sensitive-token"
        ));

        assertFalse(first.text().contains("?token="));

        assertTrue(first.html().contains("Accept the invitation"));
        assertTrue(first.html().contains(
                "/invitations/accept#token=sensitive-token"
        ));

        assertFalse(data.toString().contains("member@example.com"));
        assertFalse(data.toString().contains("key-v1"));
        assertFalse(first.toString().contains("sensitive-token"));
    }
}

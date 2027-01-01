package com.teamos.membership.email;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teamos.membership.config.InvitationEmailProperties;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class ResendEmailAdapterTest {

    private static final UUID OUTBOX_ID =
            UUID.fromString("71391a49-d8f3-4f98-9e09-9cf16f011001");

    @Test
    void sendsDocumentedPayloadWithBearerUserAgentAndStableIdempotencyKey() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.resend.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        ResendEmailAdapter adapter = adapter(builder.build());
        ResendEmailRequest email = request();

        server.expect(requestTo("https://api.resend.com/emails"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-api-key"))
                .andExpect(header(HttpHeaders.USER_AGENT, "TeamOS-Invitation-Outbox/1.0"))
                .andExpect(header("Idempotency-Key", "teamos-invitation-outbox/" + OUTBOX_ID))
                .andExpect(content().json("""
                        {
                          "from": "TeamOS <invites@example.com>",
                          "to": ["delivered@resend.dev"],
                          "subject": "Invitation",
                          "html": "<p>Invitation</p>",
                          "text": "Invitation"
                        }
                        """))
                .andRespond(withSuccess("{\"id\":\"resend-message-id\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.resend.com/emails"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Idempotency-Key", "teamos-invitation-outbox/" + OUTBOX_ID))
                .andExpect(content().json("""
                        {
                          "from": "TeamOS <invites@example.com>",
                          "to": ["delivered@resend.dev"],
                          "subject": "Invitation",
                          "html": "<p>Invitation</p>",
                          "text": "Invitation"
                        }
                        """))
                .andRespond(withSuccess("{\"id\":\"resend-message-id\"}", MediaType.APPLICATION_JSON));

        assertEquals("resend-message-id", adapter.send(email, OUTBOX_ID));
        assertEquals("resend-message-id", adapter.send(email, OUTBOX_ID));
        server.verify();
        assertEquals(
                "teamos-invitation-outbox/" + OUTBOX_ID,
                ResendEmailAdapter.idempotencyKey(OUTBOX_ID)
        );
    }

    @Test
    void manualResendUsesNewKeyWhileAutomaticAttemptsKeepThatGenerationKey() {
        String initialKey = ResendEmailAdapter.idempotencyKey(OUTBOX_ID, 0);
        String resendKey = ResendEmailAdapter.idempotencyKey(OUTBOX_ID, 1);

        assertEquals("teamos-invitation-outbox/" + OUTBOX_ID, initialKey);
        assertEquals("teamos-invitation-outbox/" + OUTBOX_ID + "/resend/1", resendKey);
        assertEquals(resendKey, ResendEmailAdapter.idempotencyKey(OUTBOX_ID, 1));
    }

    @Test
    void sendsTheExplicitIdempotencyKeyExactlyAsGiven() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.resend.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        ResendEmailAdapter adapter = adapter(builder.build());
        String key = "another-purpose/" + OUTBOX_ID;
        server.expect(requestTo("https://api.resend.com/emails"))
                .andExpect(header("Idempotency-Key", key))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-api-key"))
                .andRespond(withSuccess("{\"id\":\"resend-message-id\"}", MediaType.APPLICATION_JSON));

        assertEquals("resend-message-id", adapter.send(request(), key));
        server.verify();
    }

    @Test
    void rejectsUnusableIdempotencyKeysWithoutCallingTheProvider() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.resend.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        ResendEmailAdapter adapter = adapter(builder.build());

        for (String key : new String[] {null, "", "   ", "a\r\nb", "k".repeat(257)}) {
            assertThrows(IllegalArgumentException.class, () -> adapter.send(request(), key));
        }
        server.verify();
    }

    @Test
    void explicitKeySendClassifiesFailuresLikeTheInvitationSend() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.resend.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        ResendEmailAdapter adapter = adapter(builder.build());
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withStatus(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE));

        ResendDeliveryException exception = assertThrows(
                ResendDeliveryException.class,
                () -> adapter.send(request(), "another-purpose/1")
        );

        assertEquals(ResendDeliveryException.Category.RETRYABLE, exception.getCategory());
        server.verify();
    }

    @Test
    void classifiesRateLimitAndServerResponsesAsRetryable() {
        assertStatusCategory(409, ResendDeliveryException.Category.RETRYABLE);
        assertStatusCategory(429, ResendDeliveryException.Category.RETRYABLE);
        assertStatusCategory(503, ResendDeliveryException.Category.RETRYABLE);
    }

    @Test
    void distinguishesPermanentIdempotencyMismatchFromConcurrentRequestConflict() {
        assertStatusCategory(
                409,
                "{\"name\":\"invalid_idempotent_request\"}",
                ResendDeliveryException.Category.PERMANENT
        );
        assertStatusCategory(
                409,
                "{\"name\":\"concurrent_idempotent_requests\"}",
                ResendDeliveryException.Category.RETRYABLE
        );
    }

    @Test
    void classifiesRequestRejectionAsPermanentWithoutExposingResponseBody() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.resend.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        ResendEmailAdapter adapter = adapter(builder.build());
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withStatus(org.springframework.http.HttpStatus.BAD_REQUEST)
                        .body("sensitive provider response"));

        ResendDeliveryException exception = assertThrows(
                ResendDeliveryException.class,
                () -> adapter.send(request(), OUTBOX_ID)
        );

        assertEquals(ResendDeliveryException.Category.PERMANENT, exception.getCategory());
        assertFalse(exception.getMessage().contains("sensitive provider response"));
        server.verify();
    }

    @Test
    void treatsMalformedSuccessBodyAsRetryableAndDoesNotExposeIt() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.resend.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        ResendEmailAdapter adapter = adapter(builder.build());
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withSuccess("{not-json", MediaType.APPLICATION_JSON));

        ResendDeliveryException exception = assertThrows(
                ResendDeliveryException.class,
                () -> adapter.send(request(), OUTBOX_ID)
        );

        assertEquals(ResendDeliveryException.Category.RETRYABLE, exception.getCategory());
        assertFalse(exception.getMessage().contains("{not-json"));
        server.verify();
    }

    @Test
    void networkFailureIsRetryableAndRequestToStringRedactsTokenContent() {
        RestClient client = RestClient.builder()
                .requestFactory((uri, method) -> {
                    throw new ResourceAccessException("connection timed out");
                })
                .build();
        ResendEmailAdapter adapter = adapter(client);
        ResendEmailRequest email = request();

        ResendDeliveryException exception = assertThrows(
                ResendDeliveryException.class,
                () -> adapter.send(email, OUTBOX_ID)
        );

        assertEquals(ResendDeliveryException.Category.RETRYABLE, exception.getCategory());
        assertTrue(email.toString().contains("<redacted>"));
        assertFalse(email.toString().contains("Invitation"));
    }

    private static void assertStatusCategory(
            int status,
            ResendDeliveryException.Category expectedCategory
    ) {
        assertStatusCategory(status, "provider error body", expectedCategory);
    }

    private static void assertStatusCategory(
            int status,
            String body,
            ResendDeliveryException.Category expectedCategory
    ) {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.resend.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        ResendEmailAdapter adapter = adapter(builder.build());
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withStatus(org.springframework.http.HttpStatus.valueOf(status))
                        .body(body));

        ResendDeliveryException exception = assertThrows(
                ResendDeliveryException.class,
                () -> adapter.send(request(), OUTBOX_ID)
        );

        assertEquals(expectedCategory, exception.getCategory());
        assertEquals(status, exception.getHttpStatus());
        assertFalse(exception.getMessage().contains(body));
        server.verify();
    }

    private static ResendEmailAdapter adapter(RestClient client) {
        InvitationEmailProperties properties = new InvitationEmailProperties();
        properties.setResendApiKey("test-api-key");
        return new ResendEmailAdapter(client, new ObjectMapper(), properties);
    }

    private static ResendEmailRequest request() {
        return new ResendEmailRequest(
                "TeamOS <invites@example.com>",
                List.of("delivered@resend.dev"),
                "Invitation",
                "<p>Invitation</p>",
                "Invitation"
        );
    }
}

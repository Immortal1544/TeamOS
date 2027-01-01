
package com.teamos.membership.email;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.teamos.membership.config.InvitationEmailProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.util.Objects;
import java.util.UUID;

@Component
public class ResendEmailAdapter {

    private static final String USER_AGENT = "TeamOS-Invitation-Outbox/1.0";
    private static final String IDEMPOTENCY_PREFIX = "teamos-invitation-outbox/";
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 256;

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final InvitationEmailProperties properties;

    public ResendEmailAdapter(
            RestClient resendRestClient,
            ObjectMapper objectMapper,
            InvitationEmailProperties properties
    ) {
        this.restClient = resendRestClient;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    public String send(ResendEmailRequest request, UUID outboxId) {
        return send(request, outboxId, 0);
    }

    public String send(ResendEmailRequest request, UUID outboxId, int deliveryGeneration) {
        Objects.requireNonNull(request, "Email request must not be null");
        Objects.requireNonNull(outboxId, "Outbox ID must not be null");
        if (deliveryGeneration < 0) {
            throw new IllegalArgumentException("Delivery generation must not be negative");
        }

        return send(request, idempotencyKey(outboxId, deliveryGeneration));
    }

    /**
     * Sends with a caller-chosen idempotency key. The caller must keep the key stable across
     * retries of one message and prefix it with its purpose so that features cannot collide.
     */
    public String send(ResendEmailRequest request, String idempotencyKey) {
        Objects.requireNonNull(request, "Email request must not be null");
        requireValidIdempotencyKey(idempotencyKey);

        try {
            return restClient.post()
                    .uri("/emails")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(
                            HttpHeaders.AUTHORIZATION,
                            "Bearer " + properties.getResendApiKey()
                    )
                    .header(HttpHeaders.USER_AGENT, USER_AGENT)
                    .header("Idempotency-Key", idempotencyKey)
                    .body(request)
                    .exchange((httpRequest, response) -> readResponse(response));

        } catch (ResendDeliveryException exception) {
            throw exception;

        } catch (RestClientException exception) {
            throw new ResendDeliveryException(
                    ResendDeliveryException.Category.RETRYABLE,
                    null,
                    "Resend request failed",
                    exception
            );
        }
    }

    private static void requireValidIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null
                || idempotencyKey.isBlank()
                || idempotencyKey.length() > MAX_IDEMPOTENCY_KEY_LENGTH
                || idempotencyKey.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Idempotency key is invalid");
        }
    }

    static String idempotencyKey(UUID outboxId) {
        return IDEMPOTENCY_PREFIX + outboxId;
    }

    static String idempotencyKey(UUID outboxId, int deliveryGeneration) {
        if (deliveryGeneration < 0) {
            throw new IllegalArgumentException("Delivery generation must not be negative");
        }
        return deliveryGeneration == 0
                ? idempotencyKey(outboxId)
                : idempotencyKey(outboxId) + "/resend/" + deliveryGeneration;
    }

    private String readResponse(ClientHttpResponse response) throws IOException {
        int status = response.getStatusCode().value();

        if (status < 200 || status >= 300) {
            throw classifyStatus(status, response);
        }

        ResendSendEmailResponse body;

        try {
            body = objectMapper.readValue(
                    response.getBody(),
                    ResendSendEmailResponse.class
            );
        } catch (JsonProcessingException exception) {
            throw new ResendDeliveryException(
                    ResendDeliveryException.Category.RETRYABLE,
                    status,
                    "Resend returned an invalid success response"
            );
        }

        if (body == null
                || body.id() == null
                || body.id().isBlank()
                || body.id().length() > 255) {

            throw new ResendDeliveryException(
                    ResendDeliveryException.Category.RETRYABLE,
                    status,
                    "Resend returned an invalid success response"
            );
        }

        return body.id();
    }

    private ResendDeliveryException classifyStatus(
            int status,
            ClientHttpResponse response
    ) throws IOException {

        if (status == 409) {
            try {
                ResendErrorResponse error = objectMapper.readValue(
                        response.getBody(),
                        ResendErrorResponse.class
                );

                if (error != null
                        && "invalid_idempotent_request".equals(error.name())) {

                    return new ResendDeliveryException(
                            ResendDeliveryException.Category.PERMANENT,
                            status,
                            "Resend rejected an idempotency key with a different payload"
                    );
                }

            } catch (JsonProcessingException ignored) {
                return new ResendDeliveryException(
                        ResendDeliveryException.Category.RETRYABLE,
                        status,
                        "Resend returned an unrecognized error response"
                );
            }
        }

        boolean retryable = status == 408
                || status == 409
                || status == 429
                || status >= 500;

        return new ResendDeliveryException(
                retryable
                        ? ResendDeliveryException.Category.RETRYABLE
                        : ResendDeliveryException.Category.PERMANENT,
                status,
                retryable
                        ? "Resend request should be retried"
                        : "Resend rejected the request"
        );
    }
}

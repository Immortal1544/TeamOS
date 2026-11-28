package com.teamos.notification.websocket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgreSqlTestContainerConfiguration.class)
class NotificationWebSocketHandshakeIntegrationTest {

    private static final String TRUSTED_ORIGIN = "http://localhost:5173";
    private static final String PASSWORD = "valid-test-password-123";

    private final TestRestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final int port;
    private WebSocketStompClient stompClient;

    @Autowired
    NotificationWebSocketHandshakeIntegrationTest(
            TestRestTemplate restTemplate,
            ObjectMapper objectMapper,
            @LocalServerPort int port
    ) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
        this.port = port;
    }

    @AfterEach
    void stopStompClient() {
        if (stompClient != null) {
            stompClient.stop();
        }
    }

    @Test
    void rejectsUnauthenticatedHandshake() throws Exception {
        stompClient = newClient();
        assertHandshakeRejected(new WebSocketHttpHeaders(), TRUSTED_ORIGIN, null);
    }

    @Test
    void rejectsAuthenticatedHandshakeFromUntrustedOrigin() throws Exception {
        Account account = createAccount();
        stompClient = newClient();
        assertHandshakeRejected(account.webSocketHeaders(), "https://attacker.example", null);
    }

    @Test
    void acceptsAuthenticatedSessionAndValidCsrfConnect() throws Exception {
        Account account = createAccount();
        stompClient = newClient();

        StompHeaders connectHeaders = new StompHeaders();
        connectHeaders.add(account.csrfHeaderName(), account.csrfToken());
        StompSession session = stompClient.connectAsync(
                        webSocketUri(),
                        account.webSocketHeaders(),
                        connectHeaders,
                        sessionHandler()
                )
                .get(10, TimeUnit.SECONDS);

        assertNotNull(session);
        assertTrue(session.isConnected());
        session.disconnect();
    }

    private void assertHandshakeRejected(
            WebSocketHttpHeaders headers,
            String origin,
            StompHeaders connectHeaders
    ) throws Exception {
        headers.setOrigin(origin);
        try {
            var connection = connectHeaders == null
                    ? stompClient.connectAsync(
                            webSocketUri(),
                            headers,
                            sessionHandler()
                    )
                    : stompClient.connectAsync(
                            webSocketUri(),
                            headers,
                            connectHeaders,
                            sessionHandler()
                    );
            StompSession unexpected = connection.get(5, TimeUnit.SECONDS);
            unexpected.disconnect();
            throw new AssertionError("WebSocket connection should have been rejected");
        } catch (ExecutionException expected) {
            // The HTTP upgrade or STOMP CONNECT was rejected by the security chain.
        }
    }

    private Account createAccount() throws Exception {
        ResponseEntity<String> csrfResponse = restTemplate.getForEntity(
                "http://localhost:" + port + "/api/v1/auth/csrf",
                String.class
        );
        JsonNode csrfJson = objectMapper.readTree(csrfResponse.getBody());
        String csrfToken = csrfJson.get("token").asText();
        String csrfHeaderName = csrfJson.get("headerName").asText();
        String cookie = firstCookie(csrfResponse.getHeaders());

        String unique = UUID.randomUUID().toString();
        String email = "websocket-" + unique + "@example.com";
        String slug = "ws-" + unique;
        HttpHeaders registrationHeaders = new HttpHeaders();
        registrationHeaders.setContentType(MediaType.APPLICATION_JSON);
        registrationHeaders.set(csrfHeaderName, csrfToken);
        registrationHeaders.add(HttpHeaders.COOKIE, cookie);
        ResponseEntity<String> registration = restTemplate.postForEntity(
                "http://localhost:" + port + "/api/v1/auth/register",
                new HttpEntity<>(Map.of(
                        "email", email,
                        "password", PASSWORD,
                        "organizationName", "WebSocket Test",
                        "organizationSlug", slug
                ), registrationHeaders),
                String.class
        );
        assertTrue(registration.getStatusCode().is2xxSuccessful());

        HttpHeaders loginHeaders = new HttpHeaders();
        loginHeaders.setContentType(MediaType.APPLICATION_JSON);
        loginHeaders.set(csrfHeaderName, csrfToken);
        loginHeaders.add(HttpHeaders.COOKIE, cookie);
        ResponseEntity<String> login = restTemplate.postForEntity(
                "http://localhost:" + port + "/api/v1/auth/login",
                new HttpEntity<>(Map.of("email", email, "password", PASSWORD), loginHeaders),
                String.class
        );
        assertTrue(login.getStatusCode().is2xxSuccessful());

        String authenticatedCookie = firstCookie(login.getHeaders());
        WebSocketHttpHeaders webSocketHeaders = new WebSocketHttpHeaders();
        webSocketHeaders.setOrigin(TRUSTED_ORIGIN);
        webSocketHeaders.add(HttpHeaders.COOKIE, authenticatedCookie);
        return new Account(webSocketHeaders, csrfHeaderName, csrfToken);
    }

    private static String firstCookie(HttpHeaders headers) {
        List<String> setCookies = headers.get(HttpHeaders.SET_COOKIE);
        if (setCookies == null || setCookies.isEmpty()) {
            throw new AssertionError("Expected session cookie in response");
        }
        return setCookies.get(0).split(";", 2)[0];
    }

    private WebSocketStompClient newClient() {
        return new WebSocketStompClient(new StandardWebSocketClient());
    }

    private String webSocketUri() {
        return "ws://localhost:" + port + "/ws";
    }

    private static StompSessionHandlerAdapter sessionHandler() {
        return new StompSessionHandlerAdapter() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return byte[].class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                // This handshake test does not consume application messages.
            }
        };
    }

    private record Account(
            WebSocketHttpHeaders webSocketHeaders,
            String csrfHeaderName,
            String csrfToken
    ) {
    }
}

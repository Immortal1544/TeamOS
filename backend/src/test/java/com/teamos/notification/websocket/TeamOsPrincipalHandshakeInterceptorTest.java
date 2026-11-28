package com.teamos.notification.websocket;

import com.teamos.security.TeamOsPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.socket.WebSocketHandler;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TeamOsPrincipalHandshakeInterceptorTest {

    private final TeamOsPrincipalHandshakeInterceptor interceptor =
            new TeamOsPrincipalHandshakeInterceptor();
    private final ServerHttpResponse response = mock(ServerHttpResponse.class);
    private final WebSocketHandler handler = mock(WebSocketHandler.class);

    @Test
    void acceptsAuthenticatedTeamOsSessionPrincipal() {
        TeamOsPrincipal principal = new TeamOsPrincipal(
                UUID.randomUUID(),
                "user@example.com",
                null
        );
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        );

        assertTrue(interceptor.beforeHandshake(
                request(authentication), response, handler, Map.of()
        ));
    }

    @Test
    void rejectsMissingAuthenticationAndOtherPrincipalTypes() {
        assertFalse(interceptor.beforeHandshake(request(null), response, handler, Map.of()));
        Authentication otherPrincipal = UsernamePasswordAuthenticationToken.authenticated(
                "user@example.com",
                null,
                java.util.List.of()
        );
        assertFalse(interceptor.beforeHandshake(
                request(otherPrincipal), response, handler, Map.of()
        ));
    }

    private static ServerHttpRequest request(Authentication authentication) {
        ServerHttpRequest request = mock(ServerHttpRequest.class);
        when(request.getPrincipal()).thenReturn(authentication);
        return request;
    }
}

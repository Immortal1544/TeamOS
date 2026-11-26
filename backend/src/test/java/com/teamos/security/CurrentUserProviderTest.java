package com.teamos.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CurrentUserProviderTest {

    private final CurrentUserProvider currentUserProvider = new CurrentUserProvider();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void returnsUserIdFromAuthenticatedPrincipal() {
        UUID userId = UUID.randomUUID();
        TeamOsPrincipal principal = new TeamOsPrincipal(userId, "user@example.com", null);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        principal,
                        null,
                        principal.getAuthorities()
                )
        );

        assertEquals(userId, currentUserProvider.getCurrentUserId());
    }

    @Test
    void rejectsUnauthenticatedPrincipal() {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.unauthenticated("user@example.com", "password")
        );

        assertThrows(
                AuthenticationCredentialsNotFoundException.class,
                currentUserProvider::getCurrentUserId
        );
    }
}

package com.teamos.notification.websocket;

import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.security.TeamOsPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.messaging.access.intercept.MessageAuthorizationContext;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;

import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NotificationSubscriptionAuthorizationManagerTest {

    private static final UUID ORGANIZATION_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();

    private MembershipAuthorizationService membershipAuthorizationService;
    private NotificationSubscriptionAuthorizationManager authorizationManager;

    @BeforeEach
    void setUp() {
        membershipAuthorizationService = mock(MembershipAuthorizationService.class);
        authorizationManager = new NotificationSubscriptionAuthorizationManager(
                membershipAuthorizationService
        );
    }

    @Test
    void allowsAuthenticatedPrincipalWithActiveOrganizationMembership() {
        when(membershipAuthorizationService.hasActiveMembership(USER_ID, ORGANIZATION_ID))
                .thenReturn(true);

        assertTrue(decision(authentication(USER_ID), destination(ORGANIZATION_ID, USER_ID)));
        verify(membershipAuthorizationService).hasActiveMembership(USER_ID, ORGANIZATION_ID);
    }

    @Test
    void rejectsSubscriptionToAnotherUsersDestination() {
        assertFalse(decision(
                authentication(USER_ID),
                destination(ORGANIZATION_ID, UUID.randomUUID())
        ));
        verifyNoInteractions(membershipAuthorizationService);
    }

    @Test
    void rejectsOrganizationWithoutActiveMembership() {
        when(membershipAuthorizationService.hasActiveMembership(USER_ID, ORGANIZATION_ID))
                .thenReturn(false);

        assertFalse(decision(authentication(USER_ID), destination(ORGANIZATION_ID, USER_ID)));
        verify(membershipAuthorizationService).hasActiveMembership(USER_ID, ORGANIZATION_ID);
    }

    @Test
    void rejectsMalformedAndUnsupportedDestinationPatterns() {
        assertFalse(decision(
                authentication(USER_ID),
                "/topic/organizations/" + ORGANIZATION_ID + "/users/" + USER_ID
        ));
        assertFalse(decision(
                authentication(USER_ID),
                "/topic/organizations/" + ORGANIZATION_ID + "/users/*/notifications"
        ));
        assertFalse(decision(
                authentication(USER_ID),
                "/topic/organizations/" + ORGANIZATION_ID + "/users/" + USER_ID
                        + "/notifications/extra"
        ));
        verifyNoInteractions(membershipAuthorizationService);
    }

    @Test
    void rejectsUnauthenticatedAndNonTeamOsPrincipals() {
        Authentication unauthenticated = UsernamePasswordAuthenticationToken.unauthenticated(
                "user@example.com",
                "password"
        );
        Authentication otherPrincipal = UsernamePasswordAuthenticationToken.authenticated(
                "user@example.com",
                null,
                java.util.List.of()
        );

        assertFalse(decision(unauthenticated, destination(ORGANIZATION_ID, USER_ID)));
        assertFalse(decision(otherPrincipal, destination(ORGANIZATION_ID, USER_ID)));
        verifyNoInteractions(membershipAuthorizationService);
    }

    private boolean decision(Authentication authentication, String destination) {
        Message<?> message = message(destination);
        MessageAuthorizationContext<?> context = new MessageAuthorizationContext<>(
                message,
                Map.of()
        );
        Supplier<Authentication> supplier = () -> authentication;
        return authorizationManager.check(supplier, context).isGranted();
    }

    private static Message<?> message(String destination) {
        SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create();
        headers.setDestination(destination);
        return MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
    }

    private static String destination(UUID organizationId, UUID userId) {
        return "/topic/organizations/" + organizationId
                + "/users/" + userId + "/notifications";
    }

    private static Authentication authentication(UUID userId) {
        TeamOsPrincipal principal = new TeamOsPrincipal(userId, "user@example.com", null);
        return UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        );
    }
}

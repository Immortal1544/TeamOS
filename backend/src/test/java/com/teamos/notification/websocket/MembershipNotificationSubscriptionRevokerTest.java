package com.teamos.notification.websocket;

import com.teamos.membership.event.MembershipRemovedEvent;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpSubscription;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.security.core.Authentication;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MembershipNotificationSubscriptionRevokerTest {

    @Test
    void revokesOnlyTheRemovedUsersExactOrganizationSubscription() {
        UUID userId = UUID.randomUUID();
        UUID organizationId = UUID.randomUUID();
        String email = "member@example.com";
        SimpUserRegistry registry = mock(SimpUserRegistry.class);
        MessageChannel clientInboundChannel = mock(MessageChannel.class);
        SimpUser user = mock(SimpUser.class);
        SimpSession session = mock(SimpSession.class);
        SimpSubscription removedOrganizationSubscription = mock(SimpSubscription.class);
        SimpSubscription otherOrganizationSubscription = mock(SimpSubscription.class);
        when(registry.getUser(email)).thenReturn(user);
        when(user.getSessions()).thenReturn(Set.of(session));
        when(session.getId()).thenReturn("session-one");
        when(session.getSubscriptions()).thenReturn(Set.of(
                removedOrganizationSubscription,
                otherOrganizationSubscription
        ));
        when(removedOrganizationSubscription.getId()).thenReturn("subscription-removed-org");
        when(removedOrganizationSubscription.getDestination()).thenReturn(
                destination(organizationId, userId)
        );
        when(otherOrganizationSubscription.getId()).thenReturn("subscription-other-org");
        when(otherOrganizationSubscription.getDestination()).thenReturn(
                destination(UUID.randomUUID(), userId)
        );
        when(clientInboundChannel.send(any(Message.class))).thenReturn(true);

        MembershipNotificationSubscriptionRevoker revoker =
                new MembershipNotificationSubscriptionRevoker(registry, clientInboundChannel);
        revoker.revokeAfterCommit(new MembershipRemovedEvent(organizationId, userId, email));

        var captor = org.mockito.ArgumentCaptor.forClass(Message.class);
        verify(clientInboundChannel).send(captor.capture());
        Message<?> unsubscribe = captor.getValue();
        assertEquals(SimpMessageType.UNSUBSCRIBE,
                SimpMessageHeaderAccessor.getMessageType(unsubscribe.getHeaders()));
        assertEquals("session-one", SimpMessageHeaderAccessor.getSessionId(unsubscribe.getHeaders()));
        assertEquals("subscription-removed-org",
                SimpMessageHeaderAccessor.getSubscriptionId(unsubscribe.getHeaders()));
        assertTrue(SimpMessageHeaderAccessor.getUser(unsubscribe.getHeaders())
                instanceof Authentication);
    }

    private static String destination(UUID organizationId, UUID userId) {
        return "/topic/organizations/" + organizationId
                + "/users/" + userId + "/notifications";
    }
}

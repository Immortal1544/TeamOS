package com.teamos.notification.websocket;

import com.teamos.membership.event.MembershipRemovedEvent;
import com.teamos.security.TeamOsPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpSubscription;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.UUID;

@Component
public class MembershipNotificationSubscriptionRevoker {

    private static final Logger LOGGER = LoggerFactory.getLogger(
            MembershipNotificationSubscriptionRevoker.class
    );
    private static final String DESTINATION_TEMPLATE =
            "/topic/organizations/%s/users/%s/notifications";

    private final SimpUserRegistry userRegistry;
    private final MessageChannel clientInboundChannel;

    public MembershipNotificationSubscriptionRevoker(
            SimpUserRegistry userRegistry,
            @Qualifier("clientInboundChannel") MessageChannel clientInboundChannel
    ) {
        this.userRegistry = userRegistry;
        this.clientInboundChannel = clientInboundChannel;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void revokeAfterCommit(MembershipRemovedEvent event) {
        try {
            SimpUser user = userRegistry.getUser(event.principalName());
            if (user == null) return;

            String destination = DESTINATION_TEMPLATE.formatted(
                    event.organizationId(),
                    event.userId()
            );
            Authentication authentication = authenticated(event.userId(), event.principalName());
            for (SimpSession session : user.getSessions()) {
                for (SimpSubscription subscription : session.getSubscriptions()) {
                    if (destination.equals(subscription.getDestination())
                            && !unsubscribe(session.getId(), subscription.getId(), authentication)) {
                        logRevocationFailure(event);
                    }
                }
            }
        } catch (RuntimeException exception) {
            LOGGER.error(
                    "Could not revoke notification subscription for user {} in organization {}",
                    event.userId(),
                    event.organizationId(),
                    exception
            );
        }
    }

    private static void logRevocationFailure(MembershipRemovedEvent event) {
        LOGGER.error(
                "Could not revoke notification subscription for user {} in organization {}",
                event.userId(),
                event.organizationId()
        );
    }

    private boolean unsubscribe(
            String sessionId,
            String subscriptionId,
            Authentication authentication
    ) {
        SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(
                SimpMessageType.UNSUBSCRIBE
        );
        headers.setSessionId(sessionId);
        headers.setSubscriptionId(subscriptionId);
        headers.setUser(authentication);
        headers.setLeaveMutable(true);
        Message<byte[]> message = MessageBuilder.createMessage(
                new byte[0],
                headers.getMessageHeaders()
        );
        return clientInboundChannel.send(message);
    }

    private static Authentication authenticated(UUID userId, String principalName) {
        TeamOsPrincipal principal = new TeamOsPrincipal(userId, principalName, null);
        return UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        );
    }
}

package com.teamos.notification.websocket;

import com.teamos.membership.service.MembershipAuthorizationService;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class NotificationMembershipOutboundAuthorizationInterceptor implements ChannelInterceptor {

    private static final Pattern NOTIFICATION_DESTINATION = Pattern.compile(
            "^/topic/organizations/([0-9a-fA-F-]{36})/users/([0-9a-fA-F-]{36})/notifications$"
    );

    private final MembershipAuthorizationService authorizationService;

    public NotificationMembershipOutboundAuthorizationInterceptor(
            MembershipAuthorizationService authorizationService
    ) {
        this.authorizationService = authorizationService;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        String destination = SimpMessageHeaderAccessor.getDestination(message.getHeaders());
        Matcher matcher = destination == null ? null : NOTIFICATION_DESTINATION.matcher(destination);
        if (matcher == null || !matcher.matches()) return message;

        try {
            UUID organizationId = UUID.fromString(matcher.group(1));
            UUID userId = UUID.fromString(matcher.group(2));
            return authorizationService.hasActiveMembership(userId, organizationId)
                    ? message
                    : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}

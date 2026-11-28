package com.teamos.notification.websocket;

import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.security.TeamOsPrincipal;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.messaging.access.intercept.MessageAuthorizationContext;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;

import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class NotificationSubscriptionAuthorizationManager
        implements AuthorizationManager<MessageAuthorizationContext<?>> {

    private static final Pattern DESTINATION_PATTERN = Pattern.compile(
            "^/topic/organizations/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-"
                    + "[0-9a-fA-F]{4}-[0-9a-fA-F]{12})/users/"
                    + "([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-"
                    + "[0-9a-fA-F]{4}-[0-9a-fA-F]{12})/notifications$"
    );

    private final MembershipAuthorizationService membershipAuthorizationService;

    public NotificationSubscriptionAuthorizationManager(
            MembershipAuthorizationService membershipAuthorizationService
    ) {
        this.membershipAuthorizationService = membershipAuthorizationService;
    }

    @Override
    public AuthorizationDecision check(
            Supplier<Authentication> authenticationSupplier,
            MessageAuthorizationContext<?> context
    ) {
        Authentication authentication = authenticationSupplier.get();
        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof TeamOsPrincipal principal)) {
            return new AuthorizationDecision(false);
        }

        Message<?> message = context.getMessage();
        String destination = SimpMessageHeaderAccessor.getDestination(message.getHeaders());
        Matcher matcher = destination == null ? null : DESTINATION_PATTERN.matcher(destination);
        if (matcher == null || !matcher.matches()) {
            return new AuthorizationDecision(false);
        }

        UUID organizationId = UUID.fromString(matcher.group(1));
        UUID destinationUserId = UUID.fromString(matcher.group(2));
        if (!principal.getUserId().equals(destinationUserId)) {
            return new AuthorizationDecision(false);
        }

        boolean allowed = membershipAuthorizationService
                .hasActiveMembership(destinationUserId, organizationId);
        return new AuthorizationDecision(allowed);
    }
}

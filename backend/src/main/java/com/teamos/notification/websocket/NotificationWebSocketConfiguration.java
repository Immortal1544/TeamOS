package com.teamos.notification.websocket;

import com.teamos.membership.service.MembershipAuthorizationService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.socket.EnableWebSocketSecurity;
import org.springframework.security.messaging.access.intercept.MessageMatcherDelegatingAuthorizationManager;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

@Configuration
@EnableWebSocketMessageBroker
@EnableWebSocketSecurity
public class NotificationWebSocketConfiguration implements WebSocketMessageBrokerConfigurer {

    private final String allowedOrigin;
    private final NotificationMembershipOutboundAuthorizationInterceptor
            notificationMembershipOutboundAuthorizationInterceptor;

    public NotificationWebSocketConfiguration(
            @Value("${teamos.security.cors.allowed-origin}") String allowedOrigin,
            NotificationMembershipOutboundAuthorizationInterceptor
                    notificationMembershipOutboundAuthorizationInterceptor
    ) {
        this.allowedOrigin = allowedOrigin;
        this.notificationMembershipOutboundAuthorizationInterceptor =
                notificationMembershipOutboundAuthorizationInterceptor;
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureClientOutboundChannel(
            ChannelRegistration registration
    ) {
        registration.interceptors(notificationMembershipOutboundAuthorizationInterceptor);
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws")
                .addInterceptors(new TeamOsPrincipalHandshakeInterceptor())
                .setAllowedOrigins(allowedOrigin);
    }

    @Bean
    AuthorizationManager<Message<?>> messageAuthorizationManager(
            MessageMatcherDelegatingAuthorizationManager.Builder messages,
            MembershipAuthorizationService membershipAuthorizationService
    ) {
        NotificationSubscriptionAuthorizationManager subscriptionAuthorization =
                new NotificationSubscriptionAuthorizationManager(
                        membershipAuthorizationService
                );
        messages
                .simpTypeMatchers(SimpMessageType.CONNECT)
                .authenticated()
                .simpTypeMatchers(SimpMessageType.DISCONNECT, SimpMessageType.UNSUBSCRIBE)
                .authenticated()
                .simpSubscribeDestMatchers(
                        "/topic/organizations/*/users/*/notifications"
                )
                .access(subscriptionAuthorization)
                .anyMessage()
                .denyAll();
        return messages.build();
    }
}

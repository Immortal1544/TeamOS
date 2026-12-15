package com.teamos.membership.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(
        prefix = "teamos.invitations.email",
        name = "worker-enabled",
        havingValue = "true"
)
public class InvitationEmailSchedulingConfiguration {
}

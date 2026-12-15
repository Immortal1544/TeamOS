package com.teamos.membership.event;

import java.util.UUID;

public record MembershipRemovedEvent(
        UUID organizationId,
        UUID userId,
        String principalName
) {
}

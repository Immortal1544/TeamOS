package com.teamos.notification.event;

import java.util.UUID;

public record NotificationCreatedEvent(
        UUID notificationId,
        UUID organizationId,
        UUID recipientId
) {
}

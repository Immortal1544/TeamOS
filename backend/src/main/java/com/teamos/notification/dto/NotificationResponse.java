package com.teamos.notification.dto;

import com.teamos.notification.entity.NotificationType;

import java.time.Instant;
import java.util.UUID;

public record NotificationResponse(
        UUID id,
        UUID organizationId,
        UUID taskId,
        NotificationType notificationType,
        Instant createdAt,
        Instant readAt
) {
}

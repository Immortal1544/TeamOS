package com.teamos.activity.dto;

import com.teamos.activity.entity.ActivityEventType;
import com.teamos.activity.entity.ActivityResourceType;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record ActivityResponse(
        UUID id,
        UUID organizationId,
        UUID actorId,
        ActivityEventType eventType,
        ActivityResourceType resourceType,
        UUID resourceId,
        Map<String, Object> metadata,
        Instant createdAt
) {
}

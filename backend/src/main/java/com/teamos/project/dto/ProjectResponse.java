package com.teamos.project.dto;

import java.time.Instant;
import java.util.UUID;

public record ProjectResponse(
        UUID id,
        UUID organizationId,
        UUID workspaceId,
        String name,
        String description,
        Instant createdAt,
        Instant updatedAt
) {
}

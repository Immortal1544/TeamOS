package com.teamos.workspace.dto;

import java.time.Instant;
import java.util.UUID;

public record WorkspaceResponse(
        UUID id,
        UUID organizationId,
        String name,
        Instant createdAt,
        Instant updatedAt
) {
}

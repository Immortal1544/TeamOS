package com.teamos.membership.dto;

import java.time.Instant;

public record InvitationPreviewData(
        String organizationName,
        Instant expiresAt
) {
}

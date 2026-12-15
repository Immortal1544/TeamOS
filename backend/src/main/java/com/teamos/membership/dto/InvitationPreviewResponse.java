package com.teamos.membership.dto;

import com.teamos.membership.entity.MembershipRole;

import java.time.Instant;

public record InvitationPreviewResponse(
        String organizationName,
        MembershipRole role,
        Instant expiresAt
) {
}

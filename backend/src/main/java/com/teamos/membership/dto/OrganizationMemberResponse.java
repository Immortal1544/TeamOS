package com.teamos.membership.dto;

import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;

import java.time.Instant;
import java.util.UUID;

public record OrganizationMemberResponse(
        UUID membershipId,
        UUID userId,
        String email,
        MembershipRole role,
        MembershipStatus status,
        Instant joinedAt
) {
}

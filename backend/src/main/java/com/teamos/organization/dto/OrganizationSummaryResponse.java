package com.teamos.organization.dto;

import com.teamos.membership.entity.MembershipRole;

import java.util.UUID;

public record OrganizationSummaryResponse(
        UUID id,
        String name,
        String slug,
        MembershipRole role
) {
}

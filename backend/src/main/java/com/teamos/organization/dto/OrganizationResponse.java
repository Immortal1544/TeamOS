package com.teamos.organization.dto;

import com.teamos.membership.entity.MembershipRole;
import com.teamos.organization.entity.OrganizationStatus;

import java.util.UUID;

public record OrganizationResponse(
        UUID id,
        String name,
        String slug,
        OrganizationStatus status,
        MembershipRole role
) {
}

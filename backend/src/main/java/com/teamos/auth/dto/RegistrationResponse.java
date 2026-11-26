package com.teamos.auth.dto;

import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;

import java.util.UUID;

public record RegistrationResponse(
        UserSummary user,
        OrganizationSummary organization,
        MembershipSummary membership
) {

    public record UserSummary(UUID id, String email) {
    }

    public record OrganizationSummary(UUID id, String name, String slug) {
    }

    public record MembershipSummary(MembershipRole role, MembershipStatus status) {
    }
}

package com.teamos.membership.dto;

import com.teamos.membership.entity.MembershipRole;
import jakarta.validation.constraints.NotNull;

public record ChangeOrganizationMemberRoleRequest(
        @NotNull MembershipRole role
) {
}

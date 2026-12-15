package com.teamos.membership.dto;

import com.teamos.membership.entity.InvitationEmailOutboxStatus;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.OrganizationInvitationStatus;

import java.time.Instant;
import java.util.UUID;

public record OrganizationInvitationResponse(
        UUID invitationId,
        String email,
        MembershipRole role,
        OrganizationInvitationStatus status,
        Instant expiresAt,
        InvitationEmailOutboxStatus deliveryStatus
) {
}

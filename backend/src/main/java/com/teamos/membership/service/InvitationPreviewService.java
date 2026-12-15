package com.teamos.membership.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.dto.InvitationPreviewData;
import com.teamos.membership.dto.InvitationPreviewResponse;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.OrganizationInvitationStatus;
import com.teamos.membership.repository.OrganizationInvitationRepository;
import com.teamos.organization.entity.OrganizationStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;

@Service
public class InvitationPreviewService {

    private final OrganizationInvitationRepository invitationRepository;
    private final OrganizationInvitationTokenService tokenService;

    public InvitationPreviewService(
            OrganizationInvitationRepository invitationRepository,
            OrganizationInvitationTokenService tokenService
    ) {
        this.invitationRepository = Objects.requireNonNull(
                invitationRepository,
                "Invitation repository must not be null"
        );
        this.tokenService = Objects.requireNonNull(tokenService, "Token service must not be null");
    }

    @Transactional(readOnly = true)
    public InvitationPreviewResponse preview(String rawToken) {
        if (!tokenService.isValidFormat(rawToken)) {
            throw unavailable();
        }

        String tokenHash = tokenService.hash(rawToken);
        InvitationPreviewData previewData = invitationRepository.findValidPreviewByTokenHash(
                        tokenHash,
                        OrganizationInvitationStatus.PENDING,
                        Instant.now(),
                        OrganizationStatus.ACTIVE
                )
                .orElseThrow(InvitationPreviewService::unavailable);
        return new InvitationPreviewResponse(
                previewData.organizationName(),
                MembershipRole.MEMBER,
                previewData.expiresAt()
        );
    }

    private static TenantResourceNotFoundException unavailable() {
        return new TenantResourceNotFoundException();
    }
}

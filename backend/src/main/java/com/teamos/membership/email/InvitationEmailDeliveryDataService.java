package com.teamos.membership.email;

import com.teamos.membership.entity.InvitationEmailOutboxStatus;
import com.teamos.membership.entity.OrganizationInvitationStatus;
import com.teamos.membership.repository.OrganizationInvitationRepository;
import com.teamos.membership.service.ClaimedInvitationEmailOutbox;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Optional;

@Service
public class InvitationEmailDeliveryDataService {

    private final OrganizationInvitationRepository invitationRepository;

    public InvitationEmailDeliveryDataService(
            OrganizationInvitationRepository invitationRepository
    ) {
        this.invitationRepository = invitationRepository;
    }

    @Transactional(readOnly = true)
    public Optional<InvitationEmailDeliveryData> loadForClaim(
            ClaimedInvitationEmailOutbox claim
    ) {
        Objects.requireNonNull(claim, "Claim must not be null");
        return invitationRepository.findDeliveryDataForCurrentClaim(
                claim.outboxId(),
                claim.attemptNumber(),
                InvitationEmailOutboxStatus.PROCESSING,
                OrganizationInvitationStatus.PENDING
        );
    }
}

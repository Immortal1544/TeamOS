package com.teamos.membership.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.entity.InvitationEmailOutbox;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.OrganizationInvitation;
import com.teamos.membership.entity.OrganizationInvitationStatus;
import com.teamos.membership.exception.MembershipConflictException;
import com.teamos.membership.exception.MembershipConstraintViolation;
import com.teamos.membership.repository.InvitationEmailOutboxRepository;
import com.teamos.membership.repository.MembershipRepository;
import com.teamos.membership.repository.OrganizationInvitationRepository;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.organization.repository.OrganizationRepository;
import com.teamos.user.entity.EmailVerificationSource;
import com.teamos.user.entity.User;
import com.teamos.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Component
final class InvitationAcceptanceWorkflow {

    private final OrganizationInvitationTokenService tokenService;
    private final OrganizationInvitationRepository invitationRepository;
    private final OrganizationEmailLockService organizationEmailLockService;
    private final OrganizationRepository organizationRepository;
    private final MembershipRepository membershipRepository;
    private final InvitationEmailOutboxRepository outboxRepository;
    private final EntityManager entityManager;
    private final UserRepository userRepository;

    InvitationAcceptanceWorkflow(
            OrganizationInvitationTokenService tokenService,
            OrganizationInvitationRepository invitationRepository,
            OrganizationEmailLockService organizationEmailLockService,
            OrganizationRepository organizationRepository,
            MembershipRepository membershipRepository,
            InvitationEmailOutboxRepository outboxRepository,
            EntityManager entityManager,
            UserRepository userRepository
    ) {
        this.tokenService = Objects.requireNonNull(tokenService, "Token service must not be null");
        this.invitationRepository = Objects.requireNonNull(
                invitationRepository,
                "Invitation repository must not be null"
        );
        this.organizationEmailLockService = Objects.requireNonNull(
                organizationEmailLockService,
                "Organization email lock service must not be null"
        );
        this.organizationRepository = Objects.requireNonNull(
                organizationRepository,
                "Organization repository must not be null"
        );
        this.membershipRepository = Objects.requireNonNull(
                membershipRepository,
                "Membership repository must not be null"
        );
        this.outboxRepository = Objects.requireNonNull(
                outboxRepository,
                "Invitation email outbox repository must not be null"
        );
        this.entityManager = Objects.requireNonNull(entityManager, "Entity manager must not be null");
        this.userRepository = Objects.requireNonNull(userRepository, "User repository must not be null");
    }

    InvitationLocator locate(String rawToken) {
        if (!tokenService.isValidFormat(rawToken)) {
            throw unavailable();
        }

        String tokenHash = tokenService.hash(rawToken);
        OrganizationInvitation invitationLocator = invitationRepository.findByTokenHash(tokenHash)
                .orElseThrow(InvitationAcceptanceWorkflow::unavailable);
        UUID organizationId = invitationLocator.getOrganizationId();
        String invitationEmail = invitationLocator.getEmailNormalized();
        entityManager.detach(invitationLocator);
        return new InvitationLocator(tokenHash, organizationId, invitationEmail);
    }

    InvitationResolution lockAndValidate(InvitationLocator locator) {
        organizationEmailLockService.acquire(locator.organizationId(), locator.emailNormalized());

        OrganizationInvitation invitation = invitationRepository
                .findByTokenHashForUpdate(locator.tokenHash())
                .orElseThrow(InvitationAcceptanceWorkflow::unavailable);
        if (invitation.getStatus() != OrganizationInvitationStatus.PENDING
                || !locator.organizationId().equals(invitation.getOrganizationId())
                || !locator.emailNormalized().equals(invitation.getEmailNormalized())) {
            throw unavailable();
        }

        Instant now = Instant.now();
        if (!invitation.getExpiresAt().isAfter(now)) {
            invitation.expire(now);
            cancelEligibleDelivery(invitation);
            return new ExpiredInvitation();
        }

        Organization organization = organizationRepository.findById(invitation.getOrganizationId())
                .filter(candidate -> candidate.getStatus() == OrganizationStatus.ACTIVE)
                .orElseThrow(InvitationAcceptanceWorkflow::unavailable);
        return new AvailableInvitation(invitation, organization, now);
    }

    void createMemberAndAccept(
            AvailableInvitation invitation,
            User user
    ) {
        if (membershipRepository.findByUserIdAndOrganizationId(
                user.getId(),
                invitation.organization().getId()
        ).isPresent()) {
            throw new MembershipConflictException();
        }

        try {
            membershipRepository.saveAndFlush(
                    Membership.createMember(user, invitation.organization())
            );
        } catch (DataIntegrityViolationException exception) {
            if (MembershipConstraintViolation.isDuplicateMembership(exception)) {
                throw new MembershipConflictException();
            }
            throw exception;
        }

        invitation.invitation().accept(invitation.now());
        cancelEligibleDelivery(invitation.invitation());

        // Accepting the emailed token proves ownership of the address. Keep this last: every
        // precondition has passed, and the user row is the final lock this transaction takes.
        userRepository.markEmailVerifiedIfUnverified(
                user.getId(),
                invitation.now(),
                EmailVerificationSource.INVITATION,
                Instant.now()
        );
    }

    private void cancelEligibleDelivery(OrganizationInvitation invitation) {
        outboxRepository.findByInvitationIdAndOrganizationIdForUpdate(
                        invitation.getId(),
                        invitation.getOrganizationId()
                )
                .ifPresent(InvitationEmailOutbox::cancelDelivery);
    }

    private static TenantResourceNotFoundException unavailable() {
        return new TenantResourceNotFoundException();
    }

    record InvitationLocator(String tokenHash, UUID organizationId, String emailNormalized) {
    }

    sealed interface InvitationResolution permits AvailableInvitation, ExpiredInvitation {
    }

    record AvailableInvitation(
            OrganizationInvitation invitation,
            Organization organization,
            Instant now
    ) implements InvitationResolution {
    }

    record ExpiredInvitation() implements InvitationResolution {
    }
}

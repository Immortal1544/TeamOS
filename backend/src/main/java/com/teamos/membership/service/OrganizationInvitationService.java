package com.teamos.membership.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.crypto.InvitationEncryptionContext;
import com.teamos.membership.crypto.InvitationTokenEncryptionService;
import com.teamos.membership.crypto.InvitationTokenEncryptionService.EncryptedInvitationToken;
import com.teamos.membership.dto.OrganizationInvitationResponse;
import com.teamos.membership.entity.InvitationEmailOutbox;
import com.teamos.membership.entity.InvitationEmailOutboxStatus;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.membership.entity.OrganizationInvitation;
import com.teamos.membership.entity.OrganizationInvitationStatus;
import com.teamos.membership.exception.MembershipConflictException;
import com.teamos.membership.repository.InvitationEmailOutboxRepository;
import com.teamos.membership.repository.MembershipRepository;
import com.teamos.membership.repository.OrganizationInvitationRepository;
import com.teamos.user.entity.User;
import com.teamos.user.service.UserService;
import com.teamos.user.util.EmailNormalizer;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class OrganizationInvitationService {

    private static final Duration INVITATION_LIFETIME = Duration.ofDays(7);
    private static final String PENDING_INVITATION_CONSTRAINT =
            "uq_organization_invitations_pending_organization_email";

    private final MembershipAuthorizationService authorizationService;
    private final OrganizationEmailLockService organizationEmailLockService;
    private final MembershipRepository membershipRepository;
    private final OrganizationInvitationRepository invitationRepository;
    private final InvitationEmailOutboxRepository outboxRepository;
    private final UserService userService;
    private final OrganizationInvitationTokenService tokenService;
    private final InvitationTokenEncryptionService encryptionService;
    private final EntityManager entityManager;

    public OrganizationInvitationService(
            MembershipAuthorizationService authorizationService,
            OrganizationEmailLockService organizationEmailLockService,
            MembershipRepository membershipRepository,
            OrganizationInvitationRepository invitationRepository,
            InvitationEmailOutboxRepository outboxRepository,
            UserService userService,
            OrganizationInvitationTokenService tokenService,
            InvitationTokenEncryptionService encryptionService,
            EntityManager entityManager
    ) {
        this.authorizationService = authorizationService;
        this.organizationEmailLockService = organizationEmailLockService;
        this.membershipRepository = membershipRepository;
        this.invitationRepository = invitationRepository;
        this.outboxRepository = outboxRepository;
        this.userService = userService;
        this.tokenService = tokenService;
        this.encryptionService = encryptionService;
        this.entityManager = entityManager;
    }

    @Transactional
    public OrganizationInvitationResponse createInvitation(UUID organizationId, String email) {
        // Use the same membership-row -> email-advisory-lock order as direct member addition.
        Membership inviterMembership = authorizationService.lockCurrentMembership(organizationId);
        authorizationService.refreshAndRequirePermissionForLockedMembership(
                inviterMembership,
                organizationId,
                OrganizationPermission.MANAGE_MEMBERS
        );
        String normalizedEmail = EmailNormalizer.normalize(email);
        organizationEmailLockService.acquire(organizationId, normalizedEmail);
        authorizationService.refreshAndRequirePermissionForLockedMembership(
                inviterMembership,
                organizationId,
                OrganizationPermission.MANAGE_MEMBERS
        );
        Optional<User> existingUser = userService.findByEmail(normalizedEmail);
        if (existingUser.isPresent()
                && membershipRepository.existsByUserIdAndOrganizationIdAndStatus(
                        existingUser.get().getId(),
                        organizationId,
                        MembershipStatus.ACTIVE
                )) {
            throw new MembershipConflictException(
                    "User is already an active member of this organization"
            );
        }

        Instant now = Instant.now();
        Optional<OrganizationInvitation> matchingPending =
                invitationRepository.findPendingByOrganizationAndEmailForUpdate(
                        organizationId,
                        normalizedEmail,
                        OrganizationInvitationStatus.PENDING
                );
        if (matchingPending.isPresent()) {
            OrganizationInvitation pending = matchingPending.get();
            if (pending.getExpiresAt().isAfter(now)) {
                throw pendingInvitationConflict();
            }
            pending.expire(now);
            cancelEligibleDelivery(organizationId, pending.getId());
            entityManager.flush();
        }

        OrganizationInvitationTokenService.GeneratedToken generatedToken = tokenService.generate();
        OrganizationInvitation invitation = OrganizationInvitation.create(
                inviterMembership.getOrganization(),
                inviterMembership.getUser(),
                normalizedEmail,
                generatedToken.tokenHash(),
                now.plus(INVITATION_LIFETIME)
        );
        try {
            invitationRepository.save(invitation);
            entityManager.flush();
        } catch (RuntimeException exception) {
            if (isPendingInvitationConflict(exception)) {
                throw pendingInvitationConflict();
            }
            throw exception;
        }

        InvitationEncryptionContext context = new InvitationEncryptionContext(
                UUID.randomUUID(),
                invitation.getId()
        );
        EncryptedInvitationToken encryptedToken = encryptionService.encrypt(
                context,
                generatedToken.rawToken()
        );
        InvitationEmailOutbox outbox = InvitationEmailOutbox.queued(
                context,
                invitation,
                encryptedToken,
                now
        );

        try {
            outboxRepository.save(outbox);
            entityManager.flush();
        } catch (RuntimeException exception) {
            if (isPendingInvitationConflict(exception)) {
                throw pendingInvitationConflict();
            }
            throw exception;
        }

        return new OrganizationInvitationResponse(
                invitation.getId(),
                invitation.getEmailNormalized(),
                MembershipRole.MEMBER,
                OrganizationInvitationStatus.PENDING,
                invitation.getExpiresAt(),
                InvitationEmailOutboxStatus.QUEUED
        );
    }

    @Transactional
    public List<OrganizationInvitationResponse> listInvitations(UUID organizationId) {
        Membership actorMembership = authorizationService.lockCurrentMembership(organizationId);
        authorizationService.refreshAndRequirePermissionForLockedMembership(
                actorMembership,
                organizationId,
                OrganizationPermission.MANAGE_MEMBERS
        );

        Instant now = Instant.now();
        List<OrganizationInvitation> invitationsToProcess =
                invitationRepository.findInvitationsRequiringExpiryWork(
                        organizationId,
                        OrganizationInvitationStatus.PENDING,
                        OrganizationInvitationStatus.EXPIRED,
                        now,
                        List.of(
                                InvitationEmailOutboxStatus.QUEUED,
                                InvitationEmailOutboxStatus.RETRY,
                                InvitationEmailOutboxStatus.PROCESSING
                        )
                );
        for (OrganizationInvitation candidate : invitationsToProcess) {
            organizationEmailLockService.acquire(
                    organizationId,
                    candidate.getEmailNormalized()
            );
            OrganizationInvitation invitation = invitationRepository
                    .findByIdAndOrganizationIdForUpdate(
                            candidate.getId(),
                            organizationId
                    )
                    .orElseThrow(TenantResourceNotFoundException::new);
            entityManager.refresh(invitation, LockModeType.PESSIMISTIC_WRITE);
            authorizationService.refreshAndRequirePermissionForLockedMembership(
                    actorMembership,
                    organizationId,
                    OrganizationPermission.MANAGE_MEMBERS
            );

            if (invitation.getStatus() == OrganizationInvitationStatus.PENDING
                    && !invitation.getExpiresAt().isAfter(now)) {
                invitation.expire(now);
                cancelEligibleDelivery(organizationId, invitation.getId());
            } else if (invitation.getStatus() == OrganizationInvitationStatus.EXPIRED) {
                cancelEligibleDelivery(organizationId, invitation.getId());
            }
        }

        entityManager.flush();
        return invitationRepository.findResponsesByOrganizationId(organizationId);
    }

    /**
     * Returns false for invitations that cannot be revoked. The caller must map
     * that result to HTTP 409 after this transaction commits, so an expiry
     * transition and its outbox cancellation are not rolled back.
     */
    @Transactional
    public boolean revokeInvitation(UUID organizationId, UUID invitationId) {
        Membership actorMembership = authorizationService.lockCurrentMembership(organizationId);
        authorizationService.refreshAndRequirePermissionForLockedMembership(
                actorMembership,
                organizationId,
                OrganizationPermission.MANAGE_MEMBERS
        );

        OrganizationInvitation invitationLocator = invitationRepository
                .findByIdAndOrganization_Id(invitationId, organizationId)
                .orElseThrow(TenantResourceNotFoundException::new);
        organizationEmailLockService.acquire(
                organizationId,
                invitationLocator.getEmailNormalized()
        );

        OrganizationInvitation invitation = invitationRepository
                .findByIdAndOrganizationIdForUpdate(invitationId, organizationId)
                .orElseThrow(TenantResourceNotFoundException::new);
        entityManager.refresh(invitation, LockModeType.PESSIMISTIC_WRITE);
        authorizationService.refreshAndRequirePermissionForLockedMembership(
                actorMembership,
                organizationId,
                OrganizationPermission.MANAGE_MEMBERS
        );

        if (invitation.getStatus() == OrganizationInvitationStatus.EXPIRED) {
            cancelEligibleDelivery(organizationId, invitation.getId());
            entityManager.flush();
            return false;
        }
        if (invitation.getStatus() != OrganizationInvitationStatus.PENDING) {
            return false;
        }

        Instant now = Instant.now();
        if (!invitation.getExpiresAt().isAfter(now)) {
            invitation.expire(now);
            cancelEligibleDelivery(organizationId, invitation.getId());
            entityManager.flush();
            return false;
        }

        invitation.revoke(now);
        cancelEligibleDelivery(organizationId, invitation.getId());
        return true;
    }

    @Transactional
    public OrganizationInvitationResponse resendFailedInvitation(
            UUID organizationId,
            UUID invitationId
    ) {
        Membership actorMembership = authorizationService.lockCurrentMembership(organizationId);
        authorizationService.refreshAndRequirePermissionForLockedMembership(
                actorMembership,
                organizationId,
                OrganizationPermission.MANAGE_MEMBERS
        );

        OrganizationInvitation invitationLocator = invitationRepository
                .findByIdAndOrganization_Id(invitationId, organizationId)
                .orElseThrow(TenantResourceNotFoundException::new);
        organizationEmailLockService.acquire(
                organizationId,
                invitationLocator.getEmailNormalized()
        );

        OrganizationInvitation invitation = invitationRepository
                .findByIdAndOrganizationIdForUpdate(invitationId, organizationId)
                .orElseThrow(TenantResourceNotFoundException::new);
        entityManager.refresh(invitation, LockModeType.PESSIMISTIC_WRITE);
        authorizationService.refreshAndRequirePermissionForLockedMembership(
                actorMembership,
                organizationId,
                OrganizationPermission.MANAGE_MEMBERS
        );

        Instant now = Instant.now();
        if (invitation.getStatus() != OrganizationInvitationStatus.PENDING
                || !invitation.getExpiresAt().isAfter(now)) {
            throw new MembershipConflictException(
                    "Only unexpired pending invitations can be resent"
            );
        }

        InvitationEmailOutbox outbox = outboxRepository
                .findByInvitationIdAndOrganizationIdForUpdate(invitationId, organizationId)
                .orElseThrow(() -> new MembershipConflictException(
                        "Invitation email is not eligible for resend"
                ));
        if (!outbox.queueManualResend(now)) {
            throw new MembershipConflictException(
                    "Only failed invitation emails can be resent"
            );
        }

        entityManager.flush();
        return new OrganizationInvitationResponse(
                invitation.getId(),
                invitation.getEmailNormalized(),
                invitation.getRole(),
                invitation.getStatus(),
                invitation.getExpiresAt(),
                outbox.getStatus()
        );
    }

    private void cancelEligibleDelivery(UUID organizationId, UUID invitationId) {
        outboxRepository.findByInvitationIdAndOrganizationIdForUpdate(
                        invitationId,
                        organizationId
                )
                .ifPresent(InvitationEmailOutbox::cancelDelivery);
    }

    private static MembershipConflictException pendingInvitationConflict() {
        return new MembershipConflictException("A pending invitation already exists for this email");
    }

    private static boolean isPendingInvitationConflict(Throwable exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof ConstraintViolationException violation
                    && PENDING_INVITATION_CONSTRAINT.equals(violation.getConstraintName())) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }
}

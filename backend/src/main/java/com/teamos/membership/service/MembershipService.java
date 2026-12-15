package com.teamos.membership.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.dto.OrganizationMemberResponse;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.membership.entity.InvitationEmailOutbox;
import com.teamos.membership.entity.OrganizationInvitation;
import com.teamos.membership.entity.OrganizationInvitationStatus;
import com.teamos.membership.event.MembershipRemovedEvent;
import com.teamos.membership.exception.MembershipConflictException;
import com.teamos.membership.exception.MembershipConstraintViolation;
import com.teamos.membership.repository.InvitationEmailOutboxRepository;
import com.teamos.membership.repository.MembershipRepository;
import com.teamos.membership.repository.OrganizationInvitationRepository;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.security.CurrentUserProvider;
import com.teamos.user.entity.User;
import com.teamos.user.service.UserService;
import com.teamos.user.util.EmailNormalizer;
import jakarta.persistence.EntityManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class MembershipService {

    private final MembershipRepository membershipRepository;
    private final CurrentUserProvider currentUserProvider;
    private final MembershipAuthorizationService authorizationService;
    private final OrganizationEmailLockService organizationEmailLockService;
    private final OrganizationInvitationRepository invitationRepository;
    private final InvitationEmailOutboxRepository outboxRepository;
    private final EntityManager entityManager;
    private final UserService userService;
    private final ApplicationEventPublisher eventPublisher;

    public MembershipService(
            MembershipRepository membershipRepository,
            CurrentUserProvider currentUserProvider,
            MembershipAuthorizationService authorizationService,
            OrganizationEmailLockService organizationEmailLockService,
            OrganizationInvitationRepository invitationRepository,
            InvitationEmailOutboxRepository outboxRepository,
            EntityManager entityManager,
            UserService userService,
            ApplicationEventPublisher eventPublisher
    ) {
        this.membershipRepository = membershipRepository;
        this.currentUserProvider = currentUserProvider;
        this.authorizationService = authorizationService;
        this.organizationEmailLockService = organizationEmailLockService;
        this.invitationRepository = invitationRepository;
        this.outboxRepository = outboxRepository;
        this.entityManager = entityManager;
        this.userService = userService;
        this.eventPublisher = eventPublisher;
    }

    @Transactional(readOnly = true)
    public Optional<Membership> findByUserIdAndOrganizationId(
            UUID userId,
            UUID organizationId
    ) {
        return membershipRepository.findByUserIdAndOrganizationId(userId, organizationId);
    }

    @Transactional(readOnly = true)
    public User requireActiveMembershipForUser(UUID userId, UUID organizationId) {
        return membershipRepository.findByUserIdAndOrganizationId(userId, organizationId)
                .filter(membership -> membership.getStatus() == MembershipStatus.ACTIVE)
                .map(Membership::getUser)
                .orElseThrow(TenantResourceNotFoundException::new);
    }

    @Transactional(readOnly = true)
    public List<Membership> findByUserId(UUID userId) {
        return membershipRepository.findByUserId(userId);
    }

    @Transactional(readOnly = true)
    public List<Membership> findByOrganizationId(UUID organizationId) {
        return membershipRepository.findByOrganizationId(organizationId);
    }

    @Transactional(readOnly = true)
    public boolean existsByUserIdAndOrganizationId(UUID userId, UUID organizationId) {
        return membershipRepository.existsByUserIdAndOrganizationId(userId, organizationId);
    }

    @Transactional(readOnly = true)
    public List<Membership> findActiveMembershipsForCurrentUser() {
        return membershipRepository.findActiveMembershipsWithActiveOrganizationsByUserId(
                currentUserProvider.getCurrentUserId(),
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
    }

    @Transactional
    public Membership createOwner(User user, Organization organization) {
        return membershipRepository.saveAndFlush(
                Membership.createOwner(user, organization)
        );
    }

    @Transactional(readOnly = true)
    public List<Membership> listOrganizationMembers(UUID organizationId) {
        authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.MANAGE_MEMBERS
        );
        return membershipRepository.findMembersWithUsersByOrganizationId(organizationId);
    }

    @Transactional
    public Membership addMember(UUID organizationId, String email) {
        // Membership row locks precede email advisory locks across the membership flows.
        // This prevents a role/removal transaction from racing authorization while this
        // request waits for another operation on the same organization/email.
        Membership actorMembership = authorizationService.lockCurrentMembership(organizationId);
        authorizationService.refreshAndRequirePermissionForLockedMembership(
                actorMembership,
                organizationId,
                OrganizationPermission.MANAGE_MEMBERS
        );
        String normalizedEmail = EmailNormalizer.normalize(email);
        organizationEmailLockService.acquire(organizationId, normalizedEmail);
        authorizationService.refreshAndRequirePermissionForLockedMembership(
                actorMembership,
                organizationId,
                OrganizationPermission.MANAGE_MEMBERS
        );
        User targetUser = userService.findByEmail(normalizedEmail)
                .orElseThrow(TenantResourceNotFoundException::new);

        if (membershipRepository.existsByUserIdAndOrganizationId(
                targetUser.getId(),
                organizationId
        )) {
            throw new MembershipConflictException();
        }

        Optional<OrganizationInvitation> pendingInvitation =
                invitationRepository.findPendingByOrganizationAndEmailForUpdate(
                        organizationId,
                        normalizedEmail,
                        OrganizationInvitationStatus.PENDING
                );
        if (pendingInvitation.isPresent()) {
            OrganizationInvitation invitation = pendingInvitation.get();
            Instant now = Instant.now();
            if (invitation.getExpiresAt().isAfter(now)) {
                throw new MembershipConflictException(
                        "A pending invitation already exists for this email"
                );
            }
            invitation.expire(now);
            outboxRepository.findByInvitationIdAndOrganizationIdForUpdate(
                            invitation.getId(),
                            organizationId
                    )
                    .ifPresent(InvitationEmailOutbox::cancelDelivery);
            entityManager.flush();
        }

        try {
            return membershipRepository.saveAndFlush(
                    Membership.createMember(targetUser, actorMembership.getOrganization())
            );
        } catch (DataIntegrityViolationException exception) {
            if (MembershipConstraintViolation.isDuplicateMembership(exception)) {
                throw new MembershipConflictException();
            }
            throw exception;
        }
    }

    @Transactional
    public OrganizationMemberResponse changeMemberRole(
            UUID organizationId,
            UUID membershipId,
            MembershipRole requestedRole
    ) {
        LockedMemberships locked = lockActorAndTargetMemberships(organizationId, membershipId);
        authorizationService.requireOwnerForLockedMembership(locked.actor(), organizationId);
        Membership target = Optional.ofNullable(locked.target())
                .orElseThrow(TenantResourceNotFoundException::new);

        if (target.getUser().getId().equals(locked.actor().getUser().getId())
                || target.getRole() == MembershipRole.OWNER
                || target.getStatus() != MembershipStatus.ACTIVE
                || !isAllowedRoleTransition(target.getRole(), requestedRole)) {
            throw new MembershipConflictException("This membership role change is not allowed");
        }

        target.changeRole(requestedRole);
        return new OrganizationMemberResponse(
                target.getId(),
                target.getUser().getId(),
                target.getUser().getEmail(),
                target.getRole(),
                target.getStatus(),
                target.getCreatedAt()
        );
    }

    @Transactional
    public void removeMember(UUID organizationId, UUID membershipId) {
        LockedMemberships locked = lockActorAndTargetMemberships(organizationId, membershipId);
        authorizationService.requirePermissionForLockedMembership(
                locked.actor(), organizationId, OrganizationPermission.MANAGE_MEMBERS);
        Membership actorMembership = locked.actor();
        Membership target = Optional.ofNullable(locked.target())
                .orElseThrow(TenantResourceNotFoundException::new);

        if (target.getUser().getId().equals(actorMembership.getUser().getId())) {
            throw new MembershipConflictException("A user cannot remove their own membership");
        }
        if (target.getRole() == MembershipRole.OWNER) {
            throw new MembershipConflictException("Owner memberships cannot be removed");
        }
        if (target.getStatus() != MembershipStatus.ACTIVE) {
            throw new MembershipConflictException("Suspended memberships cannot be removed");
        }
        if (actorMembership.getRole() == MembershipRole.ADMIN
                && target.getRole() != MembershipRole.MEMBER) {
            throw new AccessDeniedException("Access denied");
        }

        MembershipRemovedEvent event = new MembershipRemovedEvent(
                organizationId,
                target.getUser().getId(),
                target.getUser().getEmail()
        );
        membershipRepository.delete(target);
        eventPublisher.publishEvent(event);
    }

    /**
     * Lock the actor and target rows in ascending membership UUID order. The initial actor
     * lookup only discovers its immutable membership ID; role/status authorization is done
     * against the locked row after both lock attempts complete.
     */
    private LockedMemberships lockActorAndTargetMemberships(
            UUID organizationId,
            UUID targetMembershipId
    ) {
        UUID actorUserId = currentUserProvider.getCurrentUserId();
        Membership actorLocator = membershipRepository
                .findByUserIdAndOrganizationId(actorUserId, organizationId)
                .orElseThrow(() -> new AccessDeniedException("Access denied"));
        UUID actorMembershipId = actorLocator.getId();

        UUID firstId = actorMembershipId.compareTo(targetMembershipId) <= 0
                ? actorMembershipId : targetMembershipId;
        UUID secondId = actorMembershipId.equals(targetMembershipId)
                ? null
                : actorMembershipId.compareTo(targetMembershipId) <= 0
                    ? targetMembershipId : actorMembershipId;

        Membership actor = null;
        Membership target = null;
        for (UUID id : secondId == null ? List.of(firstId) : List.of(firstId, secondId)) {
            if (id.equals(actorMembershipId)) {
                actor = membershipRepository.findByIdAndOrganizationIdAndUserIdForUpdate(
                        actorMembershipId, organizationId, actorUserId
                ).orElse(null);
                if (actorMembershipId.equals(targetMembershipId)) target = actor;
            } else {
                target = membershipRepository.findByIdAndOrganizationIdForUpdate(id, organizationId)
                        .orElse(null);
            }
        }
        return new LockedMemberships(actor, target);
    }

    private record LockedMemberships(Membership actor, Membership target) { }

    private static boolean isAllowedRoleTransition(
            MembershipRole currentRole,
            MembershipRole requestedRole
    ) {
        return (currentRole == MembershipRole.MEMBER && requestedRole == MembershipRole.ADMIN)
                || (currentRole == MembershipRole.ADMIN && requestedRole == MembershipRole.MEMBER);
    }

}

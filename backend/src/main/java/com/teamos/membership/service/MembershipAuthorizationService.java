package com.teamos.membership.service;

import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.membership.repository.MembershipRepository;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.organization.repository.OrganizationRepository;
import com.teamos.security.CurrentUserProvider;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
public class MembershipAuthorizationService {

    private final CurrentUserProvider currentUserProvider;
    private final MembershipRepository membershipRepository;
    private final OrganizationRepository organizationRepository;
    private final EntityManager entityManager;

    public MembershipAuthorizationService(
            CurrentUserProvider currentUserProvider,
            MembershipRepository membershipRepository,
            OrganizationRepository organizationRepository,
            EntityManager entityManager
    ) {
        this.currentUserProvider = currentUserProvider;
        this.membershipRepository = membershipRepository;
        this.organizationRepository = organizationRepository;
        this.entityManager = entityManager;
    }

    @Transactional(readOnly = true)
    public Membership requirePermission(UUID organizationId, OrganizationPermission permission) {
        Membership membership = requireActiveMembership(organizationId);
        requirePermission(membership, permission);
        return membership;
    }

    /**
     * Locks the current actor's organization membership. Callers that must wait on another
     * lock should acquire this row first, then perform the wait, and authorize from this row.
     */
    @Transactional
    public Membership lockCurrentMembership(UUID organizationId) {
        UUID userId = currentUserProvider.getCurrentUserId();
        return membershipRepository.findByUserIdAndOrganizationIdForUpdate(userId, organizationId)
                .orElseThrow(MembershipAuthorizationService::accessDenied);
    }

    /** Refreshes and authorizes a membership already locked by this transaction. */
    @Transactional
    public void refreshAndRequirePermissionForLockedMembership(
            Membership membership,
            UUID organizationId,
            OrganizationPermission permission
    ) {
        if (membership == null) {
            throw accessDenied();
        }
        entityManager.refresh(membership, LockModeType.PESSIMISTIC_WRITE);
        requireCurrentActiveMembership(membership, organizationId);
        requirePermission(membership, permission);
    }

    @Transactional(readOnly = true)
    public void requirePermissionForLockedMembership(
            Membership membership,
            UUID organizationId,
            OrganizationPermission permission
    ) {
        requireCurrentActiveMembership(membership, organizationId);
        requirePermission(membership, permission);
    }

    @Transactional(readOnly = true)
    public void requireOwnerForLockedMembership(Membership membership, UUID organizationId) {
        requireCurrentActiveMembership(membership, organizationId);
        if (membership.getRole() != MembershipRole.OWNER) {
            throw accessDenied();
        }
    }

    @Transactional(readOnly = true)
    public Membership requireOrganizationOwner(UUID organizationId) {
        Membership membership = requireActiveMembership(organizationId);
        if (membership.getRole() != MembershipRole.OWNER) {
            throw accessDenied();
        }
        return membership;
    }

    @Transactional(readOnly = true)
    public boolean hasActiveMembership(UUID userId, UUID organizationId) {
        return membershipRepository.findByUserIdAndOrganizationId(userId, organizationId)
                .filter(candidate -> candidate.getStatus() == MembershipStatus.ACTIVE)
                .filter(candidate -> candidate.getOrganization().getStatus()
                        == OrganizationStatus.ACTIVE)
                .isPresent();
    }

    @Transactional(readOnly = true)
    public Membership requireCanManageMember(
            UUID organizationId,
            MembershipRole existingRole,
            MembershipRole requestedRole
    ) {
        Objects.requireNonNull(requestedRole, "Requested role must not be null");
        Membership membership = requireActiveMembership(organizationId);
        MembershipRole actorRole = membership.getRole();

        boolean allowed = actorRole == MembershipRole.OWNER
                || (actorRole == MembershipRole.ADMIN
                && existingRole != MembershipRole.OWNER
                && requestedRole != MembershipRole.OWNER);
        if (!allowed) {
            throw accessDenied();
        }
        return membership;
    }

    private Membership requireActiveMembership(UUID organizationId) {
        UUID userId = currentUserProvider.getCurrentUserId();
        Membership membership = membershipRepository
                .findByUserIdAndOrganizationId(userId, organizationId)
                .filter(candidate -> candidate.getStatus() == MembershipStatus.ACTIVE)
                .orElseThrow(MembershipAuthorizationService::accessDenied);

        organizationRepository.findById(organizationId)
                .filter(candidate -> candidate.getStatus() == OrganizationStatus.ACTIVE)
                .orElseThrow(MembershipAuthorizationService::accessDenied);

        return membership;
    }

    private void requireCurrentActiveMembership(Membership membership, UUID organizationId) {
        UUID userId = currentUserProvider.getCurrentUserId();
        if (membership == null
                || !membership.getUser().getId().equals(userId)
                || !membership.getOrganization().getId().equals(organizationId)
                || membership.getStatus() != MembershipStatus.ACTIVE) {
            throw accessDenied();
        }
        organizationRepository.findById(organizationId)
                .filter(candidate -> candidate.getStatus() == OrganizationStatus.ACTIVE)
                .orElseThrow(MembershipAuthorizationService::accessDenied);
    }

    private boolean isAllowed(MembershipRole role, OrganizationPermission permission) {
        return switch (permission) {
            case READ_ORGANIZATION, READ_RESOURCES, COLLABORATE_ON_TASKS -> true;
            case MANAGE_RESOURCES, MANAGE_MEMBERS, MANAGE_ORGANIZATION_PROFILE ->
                    role == MembershipRole.OWNER || role == MembershipRole.ADMIN;
            case MANAGE_ORGANIZATION_SETTINGS, TRANSFER_OWNERSHIP,
                    ARCHIVE_ORGANIZATION, DELETE_ORGANIZATION -> role == MembershipRole.OWNER;
        };
    }

    private void requirePermission(Membership membership, OrganizationPermission permission) {
        if (!isAllowed(membership.getRole(), permission)) {
            throw accessDenied();
        }
    }

    private static AccessDeniedException accessDenied() {
        return new AccessDeniedException("Access denied");
    }
}

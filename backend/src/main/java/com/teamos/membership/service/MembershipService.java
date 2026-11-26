package com.teamos.membership.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.membership.repository.MembershipRepository;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.security.CurrentUserProvider;
import com.teamos.user.entity.User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class MembershipService {

    private final MembershipRepository membershipRepository;
    private final CurrentUserProvider currentUserProvider;

    public MembershipService(
            MembershipRepository membershipRepository,
            CurrentUserProvider currentUserProvider
    ) {
        this.membershipRepository = membershipRepository;
        this.currentUserProvider = currentUserProvider;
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
}

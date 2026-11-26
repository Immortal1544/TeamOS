package com.teamos.organization.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.membership.service.MembershipService;
import com.teamos.membership.service.OrganizationPermission;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.organization.repository.OrganizationRepository;
import com.teamos.organization.util.OrganizationSlugNormalizer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@Validated
public class OrganizationService {

    private final OrganizationRepository organizationRepository;
    private final MembershipService membershipService;
    private final MembershipAuthorizationService authorizationService;

    public OrganizationService(
            OrganizationRepository organizationRepository,
            MembershipService membershipService,
            MembershipAuthorizationService authorizationService
    ) {
        this.organizationRepository = organizationRepository;
        this.membershipService = membershipService;
        this.authorizationService = authorizationService;
    }

    @Transactional(readOnly = true)
    public List<OrganizationView> findAllForCurrentUser() {
        return membershipService.findActiveMembershipsForCurrentUser().stream()
                .map(membership -> toView(membership.getOrganization(), membership.getRole()))
                .toList();
    }

    @Transactional(readOnly = true)
    public OrganizationView findForCurrentUser(UUID organizationId) {
        Membership membership = authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_ORGANIZATION
        );
        Organization organization = organizationRepository.findById(organizationId)
                .orElseThrow(TenantResourceNotFoundException::new);
        return toView(organization, membership.getRole());
    }

    @Transactional
    public OrganizationView updateName(
            UUID organizationId,
            @NotBlank @Size(max = 150) String name
    ) {
        Membership membership = authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.MANAGE_ORGANIZATION_PROFILE
        );
        Organization organization = organizationRepository.findById(organizationId)
                .orElseThrow(TenantResourceNotFoundException::new);
        organization.rename(normalizeName(name));
        return toView(organization, membership.getRole());
    }

    @Transactional(readOnly = true)
    public Optional<Organization> findBySlug(String slug) {
        return organizationRepository.findBySlug(OrganizationSlugNormalizer.normalize(slug));
    }

    @Transactional(readOnly = true)
    public boolean existsBySlug(String slug) {
        return organizationRepository.existsBySlug(OrganizationSlugNormalizer.normalize(slug));
    }

    @Transactional
    public Organization createActive(String name, String slug) {
        String normalizedSlug = OrganizationSlugNormalizer.normalize(slug);
        String normalizedName = normalizeName(name);
        return organizationRepository.saveAndFlush(
                Organization.createActive(normalizedName, normalizedSlug)
        );
    }

    private static String normalizeName(String name) {
        if (name == null) {
            throw new IllegalArgumentException("Organization name must not be null");
        }

        String normalizedName = name.strip();
        if (normalizedName.isEmpty() || normalizedName.length() > 150) {
            throw new IllegalArgumentException(
                    "Organization name must contain between 1 and 150 characters"
            );
        }

        return normalizedName;
    }

    private static OrganizationView toView(
            Organization organization,
            MembershipRole role
    ) {
        return new OrganizationView(
                organization.getId(),
                organization.getName(),
                organization.getSlug(),
                organization.getStatus(),
                role
        );
    }

    public record OrganizationView(
            UUID id,
            String name,
            String slug,
            OrganizationStatus status,
            MembershipRole role
    ) {
    }
}

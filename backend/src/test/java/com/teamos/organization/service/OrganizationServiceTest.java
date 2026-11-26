package com.teamos.organization.service;

import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.membership.service.MembershipService;
import com.teamos.membership.service.OrganizationPermission;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.organization.repository.OrganizationRepository;
import com.teamos.organization.service.OrganizationService.OrganizationView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrganizationServiceTest {

    @Mock
    private OrganizationRepository organizationRepository;

    @Mock
    private MembershipService membershipService;

    @Mock
    private MembershipAuthorizationService authorizationService;

    @InjectMocks
    private OrganizationService organizationService;

    @Test
    void findBySlugNormalizesInputAndReturnsFoundOrganization() {
        Organization organization = mock(Organization.class);
        when(organizationRepository.findBySlug("acme"))
                .thenReturn(Optional.of(organization));

        Optional<Organization> result = organizationService.findBySlug(" AcMe ");

        assertTrue(result.isPresent());
        assertEquals(organization, result.orElseThrow());
        verify(organizationRepository).findBySlug("acme");
        verifyNoMoreInteractions(organizationRepository);
    }

    @Test
    void findBySlugReturnsEmptyOptionalWhenOrganizationIsNotFound() {
        when(organizationRepository.findBySlug("missing"))
                .thenReturn(Optional.empty());

        Optional<Organization> result = organizationService.findBySlug("missing");

        assertTrue(result.isEmpty());
        verify(organizationRepository).findBySlug("missing");
        verifyNoMoreInteractions(organizationRepository);
    }

    @Test
    void existsBySlugNormalizesInputAndReturnsTrue() {
        when(organizationRepository.existsBySlug("team-42"))
                .thenReturn(true);

        assertTrue(organizationService.existsBySlug(" Team-42 "));
        verify(organizationRepository).existsBySlug("team-42");
        verifyNoMoreInteractions(organizationRepository);
    }

    @Test
    void existsBySlugReturnsFalse() {
        when(organizationRepository.existsBySlug("missing"))
                .thenReturn(false);

        assertFalse(organizationService.existsBySlug("missing"));
        verify(organizationRepository).existsBySlug("missing");
        verifyNoMoreInteractions(organizationRepository);
    }

    @Test
    void findForCurrentUserAuthorizesAndReturnsOrganizationView() {
        UUID organizationId = UUID.randomUUID();
        Membership membership = mock(Membership.class);
        Organization organization = mock(Organization.class);
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_ORGANIZATION
        )).thenReturn(membership);
        when(organizationRepository.findById(organizationId)).thenReturn(Optional.of(organization));
        when(membership.getRole()).thenReturn(MembershipRole.ADMIN);
        when(organization.getId()).thenReturn(organizationId);
        when(organization.getName()).thenReturn("Acme");
        when(organization.getSlug()).thenReturn("acme");
        when(organization.getStatus()).thenReturn(OrganizationStatus.ACTIVE);

        OrganizationView view = organizationService.findForCurrentUser(organizationId);

        assertEquals(organizationId, view.id());
        assertEquals("Acme", view.name());
        assertEquals("acme", view.slug());
        assertEquals(OrganizationStatus.ACTIVE, view.status());
        assertEquals(MembershipRole.ADMIN, view.role());
        verify(authorizationService).requirePermission(
                organizationId,
                OrganizationPermission.READ_ORGANIZATION
        );
        verify(organizationRepository).findById(organizationId);
    }

    @Test
    void updateNameRequiresProfilePermissionAndStripsName() {
        UUID organizationId = UUID.randomUUID();
        Membership membership = mock(Membership.class);
        Organization organization = mock(Organization.class);
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.MANAGE_ORGANIZATION_PROFILE
        )).thenReturn(membership);
        when(organizationRepository.findById(organizationId)).thenReturn(Optional.of(organization));
        when(membership.getRole()).thenReturn(MembershipRole.OWNER);
        when(organization.getId()).thenReturn(organizationId);
        when(organization.getName()).thenReturn("Renamed");
        when(organization.getSlug()).thenReturn("acme");
        when(organization.getStatus()).thenReturn(OrganizationStatus.ACTIVE);

        OrganizationView view = organizationService.updateName(organizationId, "  Renamed  ");

        assertEquals("Renamed", view.name());
        verify(authorizationService).requirePermission(
                organizationId,
                OrganizationPermission.MANAGE_ORGANIZATION_PROFILE
        );
        verify(organization).rename("Renamed");
    }

    @ParameterizedTest
    @NullSource
    @EmptySource
    @ValueSource(strings = {"   ", "a b", "a_b", "a/b", "-acme", "acme-", "a--b"})
    void findBySlugRejectsInvalidInputWithoutCallingRepository(String slug) {
        assertThrows(IllegalArgumentException.class, () -> organizationService.findBySlug(slug));
        verifyNoInteractions(organizationRepository);
    }

    @ParameterizedTest
    @NullSource
    @EmptySource
    @ValueSource(strings = {"   ", "a b", "a_b", "a/b", "-acme", "acme-", "a--b"})
    void existsBySlugRejectsInvalidInputWithoutCallingRepository(String slug) {
        assertThrows(IllegalArgumentException.class, () -> organizationService.existsBySlug(slug));
        verifyNoInteractions(organizationRepository);
    }
}

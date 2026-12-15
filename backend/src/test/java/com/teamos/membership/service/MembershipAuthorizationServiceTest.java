package com.teamos.membership.service;

import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.membership.repository.MembershipRepository;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.organization.repository.OrganizationRepository;
import com.teamos.security.CurrentUserProvider;
import com.teamos.user.entity.User;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MembershipAuthorizationServiceTest {

    @Mock
    private CurrentUserProvider currentUserProvider;

    @Mock
    private MembershipRepository membershipRepository;

    @Mock
    private OrganizationRepository organizationRepository;

    @Mock
    private EntityManager entityManager;

    @InjectMocks
    private MembershipAuthorizationService authorizationService;

    private UUID userId;
    private UUID organizationId;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        organizationId = UUID.randomUUID();
        when(currentUserProvider.getCurrentUserId()).thenReturn(userId);
    }

    @ParameterizedTest
    @EnumSource(MembershipRole.class)
    void everyActiveRoleCanReadOrganizationResources(MembershipRole role) {
        prepareOrganization(organizationId, role, MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);

        assertDoesNotThrow(() ->
                authorizationService.requirePermission(organizationId, OrganizationPermission.READ_RESOURCES)
        );
        verify(currentUserProvider).getCurrentUserId();
        verify(membershipRepository).findByUserIdAndOrganizationId(userId, organizationId);
        verify(organizationRepository).findById(organizationId);
        verifyNoMoreInteractions(membershipRepository, organizationRepository, currentUserProvider);
    }

    @ParameterizedTest
    @CsvSource({"OWNER,true", "ADMIN,true", "MEMBER,false"})
    void appliesResourceManagementRolePolicy(MembershipRole role, boolean allowed) {
        prepareOrganization(organizationId, role, MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);

        if (allowed) {
            assertDoesNotThrow(() ->
                    authorizationService.requirePermission(
                            organizationId,
                            OrganizationPermission.MANAGE_RESOURCES
                    )
            );
        } else {
            assertThrows(AccessDeniedException.class, () ->
                    authorizationService.requirePermission(
                            organizationId,
                            OrganizationPermission.MANAGE_RESOURCES
                    )
            );
        }
    }

    @ParameterizedTest
    @CsvSource({"OWNER,true", "ADMIN,true", "MEMBER,false"})
    void appliesOrganizationProfileUpdatePolicy(MembershipRole role, boolean allowed) {
        prepareOrganization(organizationId, role, MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);

        if (allowed) {
            assertDoesNotThrow(() ->
                    authorizationService.requirePermission(
                            organizationId,
                            OrganizationPermission.MANAGE_ORGANIZATION_PROFILE
                    )
            );
        } else {
            assertThrows(AccessDeniedException.class, () ->
                    authorizationService.requirePermission(
                            organizationId,
                            OrganizationPermission.MANAGE_ORGANIZATION_PROFILE
                    )
            );
        }
    }

    @Test
    void memberCanCollaborateOnTasksButCannotManageMembers() {
        prepareOrganization(
                organizationId,
                MembershipRole.MEMBER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );

        assertDoesNotThrow(() ->
                authorizationService.requirePermission(
                        organizationId,
                        OrganizationPermission.COLLABORATE_ON_TASKS
                )
        );
        assertThrows(AccessDeniedException.class, () ->
                authorizationService.requirePermission(
                        organizationId,
                        OrganizationPermission.MANAGE_MEMBERS
                )
        );
    }

    @ParameterizedTest
    @CsvSource({"OWNER,true", "ADMIN,false", "MEMBER,false"})
    void ownershipAdministrationIsOwnerOnly(MembershipRole role, boolean allowed) {
        prepareOrganization(organizationId, role, MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);

        if (allowed) {
            assertDoesNotThrow(() ->
                    authorizationService.requirePermission(
                            organizationId,
                            OrganizationPermission.TRANSFER_OWNERSHIP
                    )
            );
            assertDoesNotThrow(() ->
                    authorizationService.requirePermission(
                            organizationId,
                            OrganizationPermission.DELETE_ORGANIZATION
                    )
            );
        } else {
            assertThrows(AccessDeniedException.class, () ->
                    authorizationService.requirePermission(
                            organizationId,
                            OrganizationPermission.TRANSFER_OWNERSHIP
                    )
            );
            assertThrows(AccessDeniedException.class, () ->
                    authorizationService.requirePermission(
                            organizationId,
                            OrganizationPermission.DELETE_ORGANIZATION
                    )
            );
        }
    }

    @Test
    void suspendedMembershipIsDenied() {
        Membership membership = mock(Membership.class);
        when(membership.getStatus()).thenReturn(MembershipStatus.SUSPENDED);
        when(membershipRepository.findByUserIdAndOrganizationId(userId, organizationId))
                .thenReturn(Optional.of(membership));

        assertThrows(AccessDeniedException.class, () ->
                authorizationService.requirePermission(
                        organizationId,
                        OrganizationPermission.READ_RESOURCES
                )
        );
    }

    @ParameterizedTest
    @EnumSource(value = OrganizationStatus.class, names = {"SUSPENDED", "ARCHIVED"})
    void nonActiveOrganizationIsDenied(OrganizationStatus status) {
        Membership membership = mock(Membership.class);
        Organization organization = mock(Organization.class);
        when(membership.getStatus()).thenReturn(MembershipStatus.ACTIVE);
        when(organization.getStatus()).thenReturn(status);
        when(membershipRepository.findByUserIdAndOrganizationId(userId, organizationId))
                .thenReturn(Optional.of(membership));
        when(organizationRepository.findById(organizationId)).thenReturn(Optional.of(organization));

        assertThrows(AccessDeniedException.class, () ->
                authorizationService.requirePermission(
                        organizationId,
                        OrganizationPermission.READ_RESOURCES
                )
        );
    }

    @Test
    void adminCannotInviteOrManageAnOwnerOrAssignOwnerRole() {
        prepareOrganization(
                organizationId,
                MembershipRole.ADMIN,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );

        assertDoesNotThrow(() ->
                authorizationService.requireCanManageMember(
                        organizationId,
                        null,
                        MembershipRole.MEMBER
                )
        );
        assertThrows(AccessDeniedException.class, () ->
                authorizationService.requireCanManageMember(
                        organizationId,
                        null,
                        MembershipRole.OWNER
                )
        );
        assertThrows(AccessDeniedException.class, () ->
                authorizationService.requireCanManageMember(
                        organizationId,
                        MembershipRole.OWNER,
                        MembershipRole.ADMIN
                )
        );
    }

    @Test
    void ownerCanManageMemberRolesIncludingOwnerRole() {
        prepareOrganization(
                organizationId,
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );

        assertDoesNotThrow(() ->
                authorizationService.requireCanManageMember(
                        organizationId,
                        MembershipRole.ADMIN,
                        MembershipRole.OWNER
                )
        );
    }

    @Test
    void sameUserRoleDoesNotCarryAcrossOrganizations() {
        UUID anotherOrganizationId = UUID.randomUUID();
        prepareOrganization(organizationId, MembershipRole.OWNER, MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        prepareOrganization(
                anotherOrganizationId,
                MembershipRole.MEMBER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );

        assertDoesNotThrow(() ->
                authorizationService.requirePermission(organizationId, OrganizationPermission.MANAGE_RESOURCES)
        );
        assertThrows(AccessDeniedException.class, () ->
                authorizationService.requirePermission(
                        anotherOrganizationId,
                        OrganizationPermission.MANAGE_RESOURCES
                )
        );
    }

    @Test
    void refreshesLockedMembershipBeforeCheckingCurrentManagePermission() {
        Membership membership = mock(Membership.class);
        Organization organization = mock(Organization.class);
        User user = mock(User.class);
        when(membershipRepository.findByUserIdAndOrganizationIdForUpdate(userId, organizationId))
                .thenReturn(Optional.of(membership));
        when(membership.getUser()).thenReturn(user);
        when(user.getId()).thenReturn(userId);
        when(membership.getOrganization()).thenReturn(organization);
        when(organization.getId()).thenReturn(organizationId);
        when(organization.getStatus()).thenReturn(OrganizationStatus.ACTIVE);
        when(membership.getStatus()).thenReturn(MembershipStatus.ACTIVE);
        when(membership.getRole()).thenReturn(MembershipRole.MEMBER);
        when(organizationRepository.findById(organizationId)).thenReturn(Optional.of(organization));

        Membership locked = authorizationService.lockCurrentMembership(organizationId);

        assertThrows(AccessDeniedException.class, () ->
                authorizationService.refreshAndRequirePermissionForLockedMembership(
                        locked,
                        organizationId,
                        OrganizationPermission.MANAGE_MEMBERS
                )
        );

        var ordered = inOrder(entityManager, membershipRepository, membership);
        ordered.verify(membershipRepository)
                .findByUserIdAndOrganizationIdForUpdate(userId, organizationId);
        ordered.verify(entityManager).refresh(membership, LockModeType.PESSIMISTIC_WRITE);
        ordered.verify(membership).getRole();
    }

    private void prepareOrganization(
            UUID requestedOrganizationId,
            MembershipRole role,
            MembershipStatus membershipStatus,
            OrganizationStatus organizationStatus
    ) {
        Membership membership = mock(Membership.class);
        Organization organization = mock(Organization.class);

        when(membership.getRole()).thenReturn(role);
        when(membership.getStatus()).thenReturn(membershipStatus);
        when(organization.getStatus()).thenReturn(organizationStatus);
        when(membershipRepository.findByUserIdAndOrganizationId(userId, requestedOrganizationId))
                .thenReturn(Optional.of(membership));
        when(organizationRepository.findById(requestedOrganizationId))
                .thenReturn(Optional.of(organization));
    }
}

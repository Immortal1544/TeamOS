package com.teamos.membership.service;

import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.membership.repository.InvitationEmailOutboxRepository;
import com.teamos.membership.repository.MembershipRepository;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.security.CurrentUserProvider;
import com.teamos.user.service.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MembershipServiceTest {

    @Mock
    private MembershipRepository membershipRepository;

    @Mock
    private InvitationEmailOutboxRepository outboxRepository;

    @Mock
    private CurrentUserProvider currentUserProvider;

    @Mock
    private MembershipAuthorizationService authorizationService;

    @Mock
    private UserService userService;

    @InjectMocks
    private MembershipService membershipService;

    @Test
    void findByUserIdAndOrganizationIdReturnsMembership() {
        UUID userId = UUID.randomUUID();
        UUID organizationId = UUID.randomUUID();
        Membership membership = mock(Membership.class);
        when(membershipRepository.findByUserIdAndOrganizationId(userId, organizationId))
                .thenReturn(Optional.of(membership));

        Optional<Membership> result =
                membershipService.findByUserIdAndOrganizationId(userId, organizationId);

        assertTrue(result.isPresent());
        assertEquals(membership, result.orElseThrow());
        verify(membershipRepository).findByUserIdAndOrganizationId(userId, organizationId);
        verifyNoMoreInteractions(membershipRepository);
    }

    @Test
    void findByUserIdAndOrganizationIdReturnsEmptyWhenMembershipIsNotFound() {
        UUID userId = UUID.randomUUID();
        UUID organizationId = UUID.randomUUID();
        when(membershipRepository.findByUserIdAndOrganizationId(userId, organizationId))
                .thenReturn(Optional.empty());

        Optional<Membership> result =
                membershipService.findByUserIdAndOrganizationId(userId, organizationId);

        assertTrue(result.isEmpty());
        verify(membershipRepository).findByUserIdAndOrganizationId(userId, organizationId);
        verifyNoMoreInteractions(membershipRepository);
    }

    @Test
    void findByUserIdReturnsMembershipsForUser() {
        UUID userId = UUID.randomUUID();
        List<Membership> memberships = List.of(mock(Membership.class), mock(Membership.class));
        when(membershipRepository.findByUserId(userId)).thenReturn(memberships);

        List<Membership> result = membershipService.findByUserId(userId);

        assertEquals(memberships, result);
        verify(membershipRepository).findByUserId(userId);
        verifyNoMoreInteractions(membershipRepository);
    }

    @Test
    void findByOrganizationIdReturnsMembershipsForOrganization() {
        UUID organizationId = UUID.randomUUID();
        List<Membership> memberships = List.of(mock(Membership.class), mock(Membership.class));
        when(membershipRepository.findByOrganizationId(organizationId)).thenReturn(memberships);

        List<Membership> result = membershipService.findByOrganizationId(organizationId);

        assertEquals(memberships, result);
        verify(membershipRepository).findByOrganizationId(organizationId);
        verifyNoMoreInteractions(membershipRepository);
    }

    @Test
    void existsByUserIdAndOrganizationIdReturnsTrue() {
        UUID userId = UUID.randomUUID();
        UUID organizationId = UUID.randomUUID();
        when(membershipRepository.existsByUserIdAndOrganizationId(userId, organizationId))
                .thenReturn(true);

        assertTrue(membershipService.existsByUserIdAndOrganizationId(userId, organizationId));
        verify(membershipRepository).existsByUserIdAndOrganizationId(userId, organizationId);
        verifyNoMoreInteractions(membershipRepository);
    }

    @Test
    void existsByUserIdAndOrganizationIdReturnsFalse() {
        UUID userId = UUID.randomUUID();
        UUID organizationId = UUID.randomUUID();
        when(membershipRepository.existsByUserIdAndOrganizationId(userId, organizationId))
                .thenReturn(false);

        assertFalse(membershipService.existsByUserIdAndOrganizationId(userId, organizationId));
        verify(membershipRepository).existsByUserIdAndOrganizationId(userId, organizationId);
        verifyNoMoreInteractions(membershipRepository);
    }

    @Test
    void findActiveMembershipsForCurrentUserUsesPrincipalAndActiveStatuses() {
        UUID userId = UUID.randomUUID();
        List<Membership> memberships = List.of(mock(Membership.class));
        when(currentUserProvider.getCurrentUserId()).thenReturn(userId);
        when(membershipRepository.findActiveMembershipsWithActiveOrganizationsByUserId(
                userId,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        )).thenReturn(memberships);

        assertEquals(memberships, membershipService.findActiveMembershipsForCurrentUser());

        verify(currentUserProvider).getCurrentUserId();
        verify(membershipRepository).findActiveMembershipsWithActiveOrganizationsByUserId(
                userId,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE
        );
        verifyNoMoreInteractions(membershipRepository, currentUserProvider);
    }
}

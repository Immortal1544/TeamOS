package com.teamos.membership.service;

import com.teamos.auth.repository.EmailVerificationRepository;
import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.membership.entity.OrganizationInvitation;
import com.teamos.membership.entity.OrganizationInvitationStatus;
import com.teamos.membership.exception.MembershipConflictException;
import com.teamos.membership.repository.InvitationEmailOutboxRepository;
import com.teamos.membership.repository.MembershipRepository;
import com.teamos.membership.repository.OrganizationInvitationRepository;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.organization.repository.OrganizationRepository;
import com.teamos.security.CurrentUserProvider;
import com.teamos.user.entity.EmailVerificationSource;
import com.teamos.user.entity.User;
import com.teamos.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OrganizationInvitationAcceptanceServiceTest {

    @Test
    void newlyVerifyingAcceptanceInvalidatesThePendingVerification() {
        Fixture fixture = new Fixture();
        fixture.preparePendingInvitation(Instant.now().plusSeconds(3600));
        when(fixture.userRepository.markEmailVerifiedIfUnverified(
                any(), any(), any(), any()
        )).thenReturn(1);
        when(fixture.verificationRepository.currentDatabaseTimeEpochMillis())
                .thenReturn(1_000L);

        fixture.service.accept(fixture.rawToken);

        var order = inOrder(fixture.userRepository, fixture.verificationRepository);
        order.verify(fixture.userRepository).markEmailVerifiedIfUnverified(
                eq(fixture.userId), any(), eq(EmailVerificationSource.INVITATION), any()
        );
        order.verify(fixture.verificationRepository)
                .invalidateLiveByUserId(fixture.userId, Instant.ofEpochMilli(1_000L));
    }

    @Test
    void acceptanceByAnAlreadyVerifiedUserLeavesVerificationRowsAlone() {
        Fixture fixture = new Fixture();
        fixture.preparePendingInvitation(Instant.now().plusSeconds(3600));

        fixture.service.accept(fixture.rawToken);

        verifyNoInteractions(fixture.verificationRepository);
    }

    @Test
    void validAcceptanceUsesEmailLockBeforePessimisticInvitationReload() {
        Fixture fixture = new Fixture();
        fixture.preparePendingInvitation(Instant.now().plusSeconds(3600));

        OrganizationInvitationAcceptanceService.AcceptanceOutcome outcome =
                fixture.service.accept(fixture.rawToken);

        assertEquals(OrganizationInvitationAcceptanceService.AcceptanceOutcome.ACCEPTED, outcome);
        var order = inOrder(
                fixture.invitationRepository,
                fixture.entityManager,
                fixture.emailLockService
        );
        order.verify(fixture.invitationRepository).findByTokenHash(fixture.tokenHash);
        order.verify(fixture.entityManager).detach(fixture.invitation);
        order.verify(fixture.emailLockService).acquire(
                fixture.organizationId,
                fixture.invitationEmail
        );
        order.verify(fixture.invitationRepository).findByTokenHashForUpdate(fixture.tokenHash);
        verify(fixture.membershipRepository).saveAndFlush(any(Membership.class));
        verify(fixture.invitation).accept(any(Instant.class));

        var verificationOrder = inOrder(fixture.invitation, fixture.userRepository);
        verificationOrder.verify(fixture.invitation).accept(any(Instant.class));
        verificationOrder.verify(fixture.userRepository).markEmailVerifiedIfUnverified(
                eq(fixture.userId),
                any(Instant.class),
                eq(EmailVerificationSource.INVITATION),
                any(Instant.class)
        );
    }

    @Test
    void invalidTokenIsRejectedBeforeHashingOrLookup() {
        Fixture fixture = new Fixture();
        when(fixture.tokenService.isValidFormat(fixture.rawToken)).thenReturn(false);

        assertThrows(
                TenantResourceNotFoundException.class,
                () -> fixture.service.accept(fixture.rawToken)
        );

        verify(fixture.tokenService).isValidFormat(fixture.rawToken);
        verify(fixture.tokenService, never()).hash(fixture.rawToken);
        verifyNoInteractions(
                fixture.invitationRepository,
                fixture.emailLockService,
                fixture.currentUserProvider,
                fixture.userRepository,
                fixture.organizationRepository,
                fixture.membershipRepository,
                fixture.entityManager
        );
    }

    @Test
    void unknownTokenIsRejectedBeforeLocking() {
        Fixture fixture = new Fixture();
        fixture.prepareValidToken();
        when(fixture.invitationRepository.findByTokenHash(fixture.tokenHash))
                .thenReturn(Optional.empty());

        assertThrows(
                TenantResourceNotFoundException.class,
                () -> fixture.service.accept(fixture.rawToken)
        );

        verify(fixture.emailLockService, never()).acquire(any(UUID.class), any(String.class));
        verifyNoInteractions(
                fixture.currentUserProvider,
                fixture.userRepository,
                fixture.organizationRepository,
                fixture.membershipRepository,
                fixture.entityManager
        );
    }

    @Test
    void expiredPendingInvitationReturnsCommitOutcomeWithoutCreatingMembership() {
        Fixture fixture = new Fixture();
        fixture.preparePendingInvitation(Instant.EPOCH);

        OrganizationInvitationAcceptanceService.AcceptanceOutcome outcome =
                fixture.service.accept(fixture.rawToken);

        assertEquals(OrganizationInvitationAcceptanceService.AcceptanceOutcome.EXPIRED, outcome);
        verify(fixture.invitation).expire(any(Instant.class));
        verify(fixture.membershipRepository, never()).saveAndFlush(any(Membership.class));
        verify(fixture.invitation, never()).accept(any(Instant.class));
        verify(fixture.userRepository, never()).markEmailVerifiedIfUnverified(
                any(), any(), any(), any());
    }

    @Test
    void emailMismatchIsUnavailableAndDoesNotCreateMembership() {
        Fixture fixture = new Fixture();
        fixture.preparePendingInvitation(Instant.now().plusSeconds(3600));
        when(fixture.user.getEmail()).thenReturn("different@example.com");

        assertThrows(
                TenantResourceNotFoundException.class,
                () -> fixture.service.accept(fixture.rawToken)
        );

        verify(fixture.membershipRepository, never()).saveAndFlush(any(Membership.class));
        verify(fixture.invitation, never()).accept(any(Instant.class));
        verify(fixture.userRepository, never()).markEmailVerifiedIfUnverified(
                any(), any(), any(), any());
    }

    @Test
    void inactiveOrganizationIsUnavailableAndDoesNotCreateMembership() {
        Fixture fixture = new Fixture();
        fixture.preparePendingInvitation(Instant.now().plusSeconds(3600));
        when(fixture.organization.getStatus()).thenReturn(OrganizationStatus.SUSPENDED);

        assertThrows(
                TenantResourceNotFoundException.class,
                () -> fixture.service.accept(fixture.rawToken)
        );

        verify(fixture.userRepository, never()).findById(fixture.userId);
        verify(fixture.membershipRepository, never())
                .findByUserIdAndOrganizationId(fixture.userId, fixture.organizationId);
        verify(fixture.userRepository, never()).markEmailVerifiedIfUnverified(
                any(), any(), any(), any());
    }

    @Test
    void suspendedMembershipIsRejectedWithoutReactivation() {
        Fixture fixture = new Fixture();
        fixture.preparePendingInvitation(Instant.now().plusSeconds(3600));
        Membership existingMembership = mock(Membership.class);
        when(fixture.membershipRepository.findByUserIdAndOrganizationId(
                fixture.userId,
                fixture.organizationId
        )).thenReturn(Optional.of(existingMembership));
        when(existingMembership.getStatus()).thenReturn(MembershipStatus.SUSPENDED);

        assertThrows(
                MembershipConflictException.class,
                () -> fixture.service.accept(fixture.rawToken)
        );

        verify(fixture.membershipRepository, never()).saveAndFlush(any(Membership.class));
        verify(fixture.invitation, never()).accept(any(Instant.class));
        verify(fixture.userRepository, never()).markEmailVerifiedIfUnverified(
                any(), any(), any(), any());
    }

    @Test
    void duplicateMembershipConstraintRaceMapsToMembershipConflict() {
        Fixture fixture = new Fixture();
        fixture.preparePendingInvitation(Instant.now().plusSeconds(3600));
        DataIntegrityViolationException violation = new DataIntegrityViolationException(
                "Duplicate membership",
                new ConstraintViolationException(
                        "Duplicate membership",
                        new SQLException("Duplicate membership"),
                        "uq_memberships_user_organization"
                )
        );
        when(fixture.membershipRepository.saveAndFlush(any(Membership.class)))
                .thenThrow(violation);

        assertThrows(
                MembershipConflictException.class,
                () -> fixture.service.accept(fixture.rawToken)
        );

        verify(fixture.invitation, never()).accept(any(Instant.class));
        verify(fixture.userRepository, never()).markEmailVerifiedIfUnverified(
                any(), any(), any(), any());
    }

    private static final class Fixture {

        private final String rawToken = "A".repeat(43);
        private final String tokenHash = "a".repeat(64);
        private final UUID userId = UUID.randomUUID();
        private final UUID organizationId = UUID.randomUUID();
        private final String invitationEmail = "member@example.com";
        private final OrganizationInvitationTokenService tokenService =
                mock(OrganizationInvitationTokenService.class);
        private final OrganizationInvitationRepository invitationRepository =
                mock(OrganizationInvitationRepository.class);
        private final OrganizationEmailLockService emailLockService =
                mock(OrganizationEmailLockService.class);
        private final CurrentUserProvider currentUserProvider = mock(CurrentUserProvider.class);
        private final UserRepository userRepository = mock(UserRepository.class);
        private final OrganizationRepository organizationRepository =
                mock(OrganizationRepository.class);
        private final MembershipRepository membershipRepository =
                mock(MembershipRepository.class);
        private final InvitationEmailOutboxRepository outboxRepository =
                mock(InvitationEmailOutboxRepository.class);
        private final EntityManager entityManager = mock(EntityManager.class);
        private final EmailVerificationRepository verificationRepository =
                mock(EmailVerificationRepository.class);
        private final OrganizationInvitation invitation = mock(OrganizationInvitation.class);
        private final User user = mock(User.class);
        private final Organization organization = mock(Organization.class);
        private final InvitationAcceptanceWorkflow workflow = new InvitationAcceptanceWorkflow(
                tokenService,
                invitationRepository,
                emailLockService,
                organizationRepository,
                membershipRepository,
                outboxRepository,
                entityManager,
                userRepository,
                verificationRepository
        );
        private final OrganizationInvitationAcceptanceService service =
                new OrganizationInvitationAcceptanceService(
                        workflow,
                        currentUserProvider,
                        userRepository
                );

        private void prepareValidToken() {
            when(tokenService.isValidFormat(rawToken)).thenReturn(true);
            when(tokenService.hash(rawToken)).thenReturn(tokenHash);
        }

        private void preparePendingInvitation(Instant expiresAt) {
            prepareValidToken();
            when(invitationRepository.findByTokenHash(tokenHash))
                    .thenReturn(Optional.of(invitation));
            when(invitationRepository.findByTokenHashForUpdate(tokenHash))
                    .thenReturn(Optional.of(invitation));
            when(invitation.getOrganizationId()).thenReturn(organizationId);
            when(invitation.getEmailNormalized()).thenReturn(invitationEmail);
            when(invitation.getStatus()).thenReturn(OrganizationInvitationStatus.PENDING);
            when(invitation.getExpiresAt()).thenReturn(expiresAt);
            when(organizationRepository.findById(organizationId))
                    .thenReturn(Optional.of(organization));
            when(organization.getId()).thenReturn(organizationId);
            when(organization.getStatus()).thenReturn(OrganizationStatus.ACTIVE);
            when(currentUserProvider.getCurrentUserId()).thenReturn(userId);
            when(userRepository.findById(userId)).thenReturn(Optional.of(user));
            when(user.getId()).thenReturn(userId);
            when(user.getEmail()).thenReturn(invitationEmail);
            when(membershipRepository.findByUserIdAndOrganizationId(userId, organizationId))
                    .thenReturn(Optional.empty());
            when(membershipRepository.saveAndFlush(any(Membership.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));
        }
    }
}

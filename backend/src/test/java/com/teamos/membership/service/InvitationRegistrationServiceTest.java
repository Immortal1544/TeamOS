package com.teamos.membership.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.dto.InvitationRegistrationRequest;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.OrganizationInvitation;
import com.teamos.membership.entity.OrganizationInvitationStatus;
import com.teamos.membership.exception.InvalidInvitationRegistrationException;
import com.teamos.membership.repository.InvitationEmailOutboxRepository;
import com.teamos.membership.repository.MembershipRepository;
import com.teamos.membership.repository.OrganizationInvitationRepository;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.organization.repository.OrganizationRepository;
import com.teamos.user.entity.EmailVerificationSource;
import com.teamos.user.entity.User;
import com.teamos.user.repository.UserRepository;
import com.teamos.user.service.UserService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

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

class InvitationRegistrationServiceTest {

    @Test
    void normalizesEmailAndEncodesPasswordBeforeAcquiringInvitationLock() {
        Fixture fixture = new Fixture();
        fixture.preparePendingInvitation();

        assertEquals(
                InvitationRegistrationService.RegistrationOutcome.CREATED,
                fixture.service.register(new InvitationRegistrationRequest(
                        fixture.rawToken,
                        "  NEW-USER@example.com ",
                        "correct horse battery staple"
                ))
        );

        var order = inOrder(fixture.passwordEncoder, fixture.lockService, fixture.invitationRepository);
        order.verify(fixture.passwordEncoder).encode("correct horse battery staple");
        order.verify(fixture.lockService).acquire(fixture.organizationId, fixture.normalizedEmail);
        order.verify(fixture.invitationRepository)
                .findByTokenHashForUpdate(fixture.tokenHash);
        verify(fixture.userService).createForRegistration(
                fixture.normalizedEmail,
                "encoded-password"
        );
        verify(fixture.membershipRepository).saveAndFlush(any(Membership.class));
        verify(fixture.invitation).accept(any(Instant.class));
        verify(fixture.userRepository).markEmailVerifiedIfUnverified(
                eq(fixture.userId),
                any(Instant.class),
                eq(EmailVerificationSource.INVITATION),
                any(Instant.class)
        );
    }

    @Test
    void emailMismatchIsUnavailableBeforePasswordHashingOrLocking() {
        Fixture fixture = new Fixture();
        fixture.preparePendingInvitation();

        assertThrows(
                TenantResourceNotFoundException.class,
                () -> fixture.service.register(new InvitationRegistrationRequest(
                        fixture.rawToken,
                        "other@example.com",
                        "correct horse battery staple"
                ))
        );

        verify(fixture.passwordEncoder, never()).encode(any(String.class));
        verify(fixture.lockService, never()).acquire(any(UUID.class), any(String.class));
        verify(fixture.userService, never()).createForRegistration(any(String.class), any(String.class));
        verify(fixture.invitation, never()).accept(any(Instant.class));
    }

    @Test
    void passwordOverBcryptByteLimitIsRejectedBeforeInvitationLookup() {
        Fixture fixture = new Fixture();
        String passwordOverLimit = "\uD83D\uDE00".repeat(19);

        assertThrows(
                InvalidInvitationRegistrationException.class,
                () -> fixture.service.register(new InvitationRegistrationRequest(
                        fixture.rawToken,
                        fixture.normalizedEmail,
                        passwordOverLimit
                ))
        );

        verifyNoInteractions(
                fixture.invitationRepository,
                fixture.lockService,
                fixture.organizationRepository,
                fixture.membershipRepository,
                fixture.entityManager,
                fixture.userService,
                fixture.passwordEncoder
        );
    }

    @Test
    void passwordMinimumCountsUnicodeCodePoints() {
        Fixture fixture = new Fixture();
        fixture.preparePendingInvitation();
        String elevenCodePoints = "\uD83D\uDE00".repeat(11);
        String twelveCodePoints = "\uD83D\uDE00".repeat(12);
        when(fixture.passwordEncoder.encode(twelveCodePoints)).thenReturn("encoded-unicode-password");
        when(fixture.userService.createForRegistration(
                fixture.normalizedEmail,
                "encoded-unicode-password"
        )).thenReturn(fixture.user);

        assertThrows(
                InvalidInvitationRegistrationException.class,
                () -> fixture.service.register(new InvitationRegistrationRequest(
                        fixture.rawToken,
                        fixture.normalizedEmail,
                        elevenCodePoints
                ))
        );
        assertEquals(
                InvitationRegistrationService.RegistrationOutcome.CREATED,
                fixture.service.register(new InvitationRegistrationRequest(
                        fixture.rawToken,
                        fixture.normalizedEmail,
                        twelveCodePoints
                ))
        );
    }

    private static final class Fixture {

        private final String rawToken;
        private final String tokenHash;
        private final UUID userId = UUID.randomUUID();
        private final UUID organizationId = UUID.randomUUID();
        private final String normalizedEmail = "new-user@example.com";
        private final OrganizationInvitationTokenService tokenService =
                new OrganizationInvitationTokenService();
        private final OrganizationInvitationRepository invitationRepository =
                mock(OrganizationInvitationRepository.class);
        private final OrganizationEmailLockService lockService =
                mock(OrganizationEmailLockService.class);
        private final OrganizationRepository organizationRepository =
                mock(OrganizationRepository.class);
        private final MembershipRepository membershipRepository =
                mock(MembershipRepository.class);
        private final InvitationEmailOutboxRepository outboxRepository =
                mock(InvitationEmailOutboxRepository.class);
        private final EntityManager entityManager = mock(EntityManager.class);
        private final UserService userService = mock(UserService.class);
        private final UserRepository userRepository = mock(UserRepository.class);
        private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        private final OrganizationInvitation invitation = mock(OrganizationInvitation.class);
        private final Organization organization = mock(Organization.class);
        private final User user = mock(User.class);
        private final InvitationAcceptanceWorkflow workflow;
        private final InvitationRegistrationService service;

        private Fixture() {
            OrganizationInvitationTokenService.GeneratedToken generated = tokenService.generate();
            rawToken = generated.rawToken();
            tokenHash = generated.tokenHash();
            workflow = new InvitationAcceptanceWorkflow(
                    tokenService,
                    invitationRepository,
                    lockService,
                    organizationRepository,
                    membershipRepository,
                    outboxRepository,
                    entityManager,
                    userRepository,
                    mock(com.teamos.auth.repository.EmailVerificationRepository.class)
            );
            service = new InvitationRegistrationService(workflow, userService, passwordEncoder);
            when(passwordEncoder.encode("correct horse battery staple"))
                    .thenReturn("encoded-password");
        }

        private void preparePendingInvitation() {
            when(invitationRepository.findByTokenHash(tokenHash))
                    .thenReturn(Optional.of(invitation));
            when(invitationRepository.findByTokenHashForUpdate(tokenHash))
                    .thenReturn(Optional.of(invitation));
            when(invitation.getOrganizationId()).thenReturn(organizationId);
            when(invitation.getEmailNormalized()).thenReturn(normalizedEmail);
            when(invitation.getStatus()).thenReturn(OrganizationInvitationStatus.PENDING);
            when(invitation.getExpiresAt()).thenReturn(Instant.now().plusSeconds(3600));
            when(organizationRepository.findById(organizationId))
                    .thenReturn(Optional.of(organization));
            when(organization.getId()).thenReturn(organizationId);
            when(organization.getStatus()).thenReturn(OrganizationStatus.ACTIVE);
            when(userService.existsByEmail(normalizedEmail)).thenReturn(false);
            when(userService.createForRegistration(eq(normalizedEmail), eq("encoded-password")))
                    .thenReturn(user);
            when(user.getId()).thenReturn(userId);
            when(membershipRepository.findByUserIdAndOrganizationId(userId, organizationId))
                    .thenReturn(Optional.empty());
        }
    }
}

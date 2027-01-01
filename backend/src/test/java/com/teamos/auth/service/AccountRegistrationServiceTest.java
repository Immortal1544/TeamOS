package com.teamos.auth.service;

import com.teamos.auth.dto.RegistrationRequest;
import com.teamos.auth.dto.RegistrationResponse;
import com.teamos.auth.exception.InvalidRegistrationException;
import com.teamos.auth.exception.RegistrationConflictException;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.membership.service.MembershipService;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.service.OrganizationService;
import com.teamos.user.entity.User;
import com.teamos.user.service.UserService;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountRegistrationServiceTest {

    private static final String PASSWORD = "correct horse battery staple";
    private static final String PASSWORD_HASH = "$2a$10$test-hash";

    @Mock
    private UserService userService;

    @Mock
    private OrganizationService organizationService;

    @Mock
    private MembershipService membershipService;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private EmailVerificationIssuanceService emailVerificationIssuanceService;

    @InjectMocks
    private AccountRegistrationService registrationService;

    @Test
    void normalizesInputsHashesPasswordAndCreatesActiveOwnerMembership() {
        UUID userId = UUID.randomUUID();
        UUID organizationId = UUID.randomUUID();
        RegistrationRequest request = request("  Alice@Example.com  ", "  Team-42  ", PASSWORD);
        User user = mock(User.class);
        Organization organization = mock(Organization.class);
        Membership membership = mock(Membership.class);

        when(userService.existsByEmail("alice@example.com")).thenReturn(false);
        when(organizationService.existsBySlug("team-42")).thenReturn(false);
        when(passwordEncoder.encode(PASSWORD)).thenReturn(PASSWORD_HASH);
        when(userService.createForRegistration("alice@example.com", PASSWORD_HASH)).thenReturn(user);
        when(organizationService.createActive("Acme Team", "team-42")).thenReturn(organization);
        when(membershipService.createOwner(user, organization)).thenReturn(membership);
        when(user.getId()).thenReturn(userId);
        when(user.getEmail()).thenReturn("alice@example.com");
        when(organization.getId()).thenReturn(organizationId);
        when(organization.getName()).thenReturn("Acme Team");
        when(organization.getSlug()).thenReturn("team-42");
        when(membership.getRole()).thenReturn(MembershipRole.OWNER);
        when(membership.getStatus()).thenReturn(MembershipStatus.ACTIVE);

        RegistrationResponse response = registrationService.register(request);

        assertEquals(userId, response.user().id());
        assertEquals("alice@example.com", response.user().email());
        assertEquals(organizationId, response.organization().id());
        assertEquals("Acme Team", response.organization().name());
        assertEquals("team-42", response.organization().slug());
        assertEquals(MembershipRole.OWNER, response.membership().role());
        assertEquals(MembershipStatus.ACTIVE, response.membership().status());
        assertFalse(response.toString().contains(PASSWORD_HASH));
        verify(userService).existsByEmail("alice@example.com");
        verify(organizationService).existsBySlug("team-42");
        verify(passwordEncoder).encode(PASSWORD);
        verify(userService).createForRegistration("alice@example.com", PASSWORD_HASH);
        verify(organizationService).createActive("Acme Team", "team-42");
        verify(membershipService).createOwner(user, organization);
        verify(emailVerificationIssuanceService)
                .issue(user, com.teamos.auth.entity.EmailVerificationIssueReason.REGISTRATION);
    }

    @Test
    void rejectsExistingEmailBeforeEncodingOrWriting() {
        RegistrationRequest request = request(
                "alice@example.com",
                "team-42",
                PASSWORD
        );
        when(userService.existsByEmail("alice@example.com")).thenReturn(true);
        when(organizationService.existsBySlug("team-42")).thenReturn(false);

        assertThrows(
                RegistrationConflictException.class,
                () -> registrationService.register(request)
        );

        verify(passwordEncoder, never()).encode(PASSWORD);
        verify(userService, never()).createForRegistration("alice@example.com", PASSWORD_HASH);
        verify(organizationService, never()).createActive("Acme Team", "team-42");
        verifyNoInteractions(membershipService);
    }

    @Test
    void rejectsExistingSlugBeforeEncodingOrWriting() {
        RegistrationRequest request = request(
                "alice@example.com",
                "team-42",
                PASSWORD
        );
        when(userService.existsByEmail("alice@example.com")).thenReturn(false);
        when(organizationService.existsBySlug("team-42")).thenReturn(true);

        assertThrows(
                RegistrationConflictException.class,
                () -> registrationService.register(request)
        );

        verify(passwordEncoder, never()).encode(PASSWORD);
        verify(userService, never()).createForRegistration("alice@example.com", PASSWORD_HASH);
        verify(organizationService, never()).createActive("Acme Team", "team-42");
        verifyNoInteractions(membershipService);
    }

    @Test
    void rejectsInvalidSlugBeforeCheckingForConflicts() {
        RegistrationRequest request = request(
                "alice@example.com",
                "team--42",
                PASSWORD
        );

        assertThrows(
                InvalidRegistrationException.class,
                () -> registrationService.register(request)
        );

        verifyNoInteractions(userService, organizationService, membershipService, passwordEncoder);
    }

    @Test
    void rejectsPasswordExceedingBcryptUtf8Limit() {
        RegistrationRequest request = request(
                "alice@example.com",
                "team-42",
                "\uD83D\uDE00".repeat(19)
        );

        assertThrows(
                InvalidRegistrationException.class,
                () -> registrationService.register(request)
        );

        verifyNoInteractions(userService, organizationService, membershipService, passwordEncoder);
    }

    @Test
    void countsUnicodeCodePointsForMinimumPasswordLength() {
        RegistrationRequest request = request(
                "alice@example.com",
                "team-42",
                "\uD83D\uDE00".repeat(6)
        );

        assertThrows(
                InvalidRegistrationException.class,
                () -> registrationService.register(request)
        );

        verifyNoInteractions(userService, organizationService, membershipService, passwordEncoder);
    }

    @Test
    void translatesKnownDatabaseUniqueConstraintRaceToGenericConflict() {
        RegistrationRequest request = request(
                "alice@example.com",
                "team-42",
                PASSWORD
        );
        when(userService.existsByEmail("alice@example.com")).thenReturn(false);
        when(organizationService.existsBySlug("team-42")).thenReturn(false);
        when(passwordEncoder.encode(PASSWORD)).thenReturn(PASSWORD_HASH);
        when(userService.createForRegistration("alice@example.com", PASSWORD_HASH))
                .thenThrow(uniqueConstraintViolation("ux_users_email_lower"));

        assertThrows(
                RegistrationConflictException.class,
                () -> registrationService.register(request)
        );

        verify(organizationService, never()).createActive("Acme Team", "team-42");
        verifyNoInteractions(membershipService);
    }

    @Test
    void doesNotTranslateUnrecognizedDatabaseConstraintFailures() {
        RegistrationRequest request = request(
                "alice@example.com",
                "team-42",
                PASSWORD
        );
        DataIntegrityViolationException databaseFailure =
                uniqueConstraintViolation("ck_organizations_status");
        when(userService.existsByEmail("alice@example.com")).thenReturn(false);
        when(organizationService.existsBySlug("team-42")).thenReturn(false);
        when(passwordEncoder.encode(PASSWORD)).thenReturn(PASSWORD_HASH);
        when(userService.createForRegistration("alice@example.com", PASSWORD_HASH))
                .thenThrow(databaseFailure);

        DataIntegrityViolationException thrown = assertThrows(
                DataIntegrityViolationException.class,
                () -> registrationService.register(request)
        );

        assertEquals(databaseFailure, thrown);
    }

    private static RegistrationRequest request(String email, String slug, String password) {
        return new RegistrationRequest(email, password, " Acme Team ", slug);
    }

    private static DataIntegrityViolationException uniqueConstraintViolation(String constraintName) {
        SQLException sqlException = new SQLException("duplicate key", "23505");
        ConstraintViolationException violation = new ConstraintViolationException(
                "duplicate key",
                sqlException,
                "insert",
                constraintName
        );
        return new DataIntegrityViolationException("Persistence constraint failed", violation);
    }
}

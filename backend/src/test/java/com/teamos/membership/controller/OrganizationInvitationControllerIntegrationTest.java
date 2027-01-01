package com.teamos.membership.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.crypto.InvitationEncryptionContext;
import com.teamos.membership.crypto.InvitationTokenEncryptionService;
import com.teamos.membership.dto.OrganizationInvitationResponse;
import com.teamos.membership.entity.InvitationEmailOutbox;
import com.teamos.membership.entity.InvitationEmailOutboxStatus;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.membership.entity.OrganizationInvitation;
import com.teamos.membership.entity.OrganizationInvitationStatus;
import com.teamos.membership.repository.InvitationEmailOutboxRepository;
import com.teamos.membership.repository.OrganizationInvitationRepository;
import com.teamos.membership.service.OrganizationInvitationAcceptanceService;
import com.teamos.membership.service.OrganizationEmailLockService;
import com.teamos.membership.service.MembershipService;
import com.teamos.membership.service.OrganizationInvitationService;
import com.teamos.membership.service.OrganizationInvitationTokenService;
import com.teamos.membership.support.PostgreSqlAdvisoryLockTestSupport;
import com.teamos.organization.entity.Organization;
import com.teamos.security.TeamOsPrincipal;
import com.teamos.user.entity.User;
import com.teamos.user.util.EmailNormalizer;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.junit.jupiter.api.Timeout;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@TestPropertySource(properties = {
        "teamos.invitations.encryption.active-key-id=test-key-v1",
        "teamos.invitations.encryption.active-key-base64=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
class OrganizationInvitationControllerIntegrationTest {

    private final WebApplicationContext applicationContext;
    private final ObjectMapper objectMapper;
    private final EntityManager entityManager;
    private final PlatformTransactionManager transactionManager;
    private final JdbcTemplate jdbcTemplate;
    private final DataSource dataSource;
    private final OrganizationInvitationTokenService tokenService;
    @MockitoSpyBean
    private OrganizationEmailLockService organizationEmailLockService;
    private final OrganizationInvitationRepository invitationRepository;
    private final InvitationEmailOutboxRepository outboxRepository;
    private final OrganizationInvitationService invitationService;
    private final OrganizationInvitationAcceptanceService acceptanceService;
    private final MembershipService membershipService;
    @MockitoSpyBean
    private InvitationTokenEncryptionService encryptionService;
    private MockMvc mockMvc;

    @Autowired
    OrganizationInvitationControllerIntegrationTest(
            WebApplicationContext applicationContext,
            ObjectMapper objectMapper,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager,
            JdbcTemplate jdbcTemplate,
            DataSource dataSource,
            OrganizationInvitationTokenService tokenService,
            OrganizationInvitationRepository invitationRepository,
            InvitationEmailOutboxRepository outboxRepository,
            OrganizationInvitationService invitationService,
            OrganizationInvitationAcceptanceService acceptanceService,
            MembershipService membershipService
    ) {
        this.applicationContext = applicationContext;
        this.objectMapper = objectMapper;
        this.entityManager = entityManager;
        this.transactionManager = transactionManager;
        this.jdbcTemplate = jdbcTemplate;
        this.dataSource = dataSource;
        this.tokenService = tokenService;
        this.invitationRepository = invitationRepository;
        this.outboxRepository = outboxRepository;
        this.invitationService = invitationService;
        this.acceptanceService = acceptanceService;
        this.membershipService = membershipService;
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(applicationContext)
                .apply(springSecurity())
                .build();
    }

    @AfterEach
    void clearSecurityContextAndMocks() {
        SecurityContextHolder.clearContext();
        reset(encryptionService);
        reset(organizationEmailLockService);
    }

    @Test
    void ownerAndAdminCanCreateMemberInvitationsWithNormalizedEmail() throws Exception {
        for (MembershipRole role : new MembershipRole[]{MembershipRole.OWNER, MembershipRole.ADMIN}) {
            Fixture fixture = createFixture(role);
            String inviteeEmail = " Invitee-" + UUID.randomUUID() + "@Example.COM ";

            String response = mockMvc.perform(post(invitationPath(fixture.organizationId()))
                            .session(authenticatedSession(fixture.actorId()))
                            .with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json(Map.of("email", inviteeEmail, "role", "OWNER"))))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.email").value(EmailNormalizer.normalize(inviteeEmail)))
                    .andExpect(jsonPath("$.role").value("MEMBER"))
                    .andExpect(jsonPath("$.status").value("PENDING"))
                    .andExpect(jsonPath("$.deliveryStatus").value("QUEUED"))
                    .andExpect(jsonPath("$.invitationId").exists())
                    .andExpect(jsonPath("$.expiresAt").exists())
                    .andReturn().getResponse().getContentAsString();

            OrganizationInvitationResponse created = objectMapper.readValue(
                    response,
                    OrganizationInvitationResponse.class
            );
            InvitationEmailOutbox outbox = inTransaction(() -> outboxRepository
                    .findByInvitation_Id(created.invitationId())
                    .orElseThrow());
            OrganizationInvitation invitation = inTransaction(() -> invitationRepository
                    .findByIdAndOrganization_Id(created.invitationId(), fixture.organizationId())
                    .orElseThrow());
            assertEquals(invitation.getId(), outbox.getInvitationId());
            assertEquals(invitation.getEmailNormalized(), created.email());
            assertEquals(OrganizationInvitationStatus.PENDING, invitation.getStatus());
            assertEquals(MembershipRole.MEMBER, invitation.getRole());
            assertTrue(invitation.getExpiresAt().isAfter(Instant.now().plusSeconds(6 * 24 * 60 * 60)));
            assertTrue(invitation.getExpiresAt().isBefore(Instant.now().plusSeconds(8 * 24 * 60 * 60)));
        }
    }

    @Test
    void memberCannotCreateInvitation() throws Exception {
        Fixture fixture = createFixture(MembershipRole.MEMBER);
        mockMvc.perform(post(invitationPath(fixture.organizationId()))
                        .session(authenticatedSession(fixture.actorId()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", "invitee@example.com"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void ownerAndAdminCanListOrganizationInvitations() throws Exception {
        for (MembershipRole role : new MembershipRole[]{MembershipRole.OWNER, MembershipRole.ADMIN}) {
            Fixture fixture = createFixture(role);
            InvitationFixture invitation = createInvitationWithOutbox(
                    fixture,
                    "list-" + UUID.randomUUID() + "@example.com",
                    Instant.now().plusSeconds(3600)
            );

            mockMvc.perform(get(invitationPath(fixture.organizationId()))
                            .session(authenticatedSession(fixture.actorId())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].invitationId").value(invitation.invitationId().toString()))
                    .andExpect(jsonPath("$[0].email").exists())
                    .andExpect(jsonPath("$[0].role").value("MEMBER"))
                    .andExpect(jsonPath("$[0].status").value("PENDING"))
                    .andExpect(jsonPath("$[0].expiresAt").exists())
                    .andExpect(jsonPath("$[0].deliveryStatus").value("QUEUED"));
        }
    }

    @Test
    void memberCannotListInvitations() throws Exception {
        Fixture fixture = createFixture(MembershipRole.MEMBER);

        mockMvc.perform(get(invitationPath(fixture.organizationId()))
                        .session(authenticatedSession(fixture.actorId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete(invitationPath(fixture.organizationId()) + "/" + UUID.randomUUID())
                        .session(authenticatedSession(fixture.actorId()))
                        .with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void ownerAndAdminCanQueueResendForFailedInvitationWithoutReplacingItsToken()
            throws Exception {
        for (MembershipRole role : new MembershipRole[]{MembershipRole.OWNER, MembershipRole.ADMIN}) {
            Fixture fixture = createFixture(role);
            InvitationFixture invitation = createInvitationWithOutbox(
                    fixture,
                    "resend-" + UUID.randomUUID() + "@example.com",
                    Instant.now().plusSeconds(3600)
            );
            markOutboxFailed(invitation.invitationId());
            byte[] encryptedTokenBefore = readOutboxState(invitation.invitationId()).tokenCiphertext();
            String resendPath = invitationPath(fixture.organizationId())
                    + "/" + invitation.invitationId() + "/resend";

            mockMvc.perform(post(resendPath)
                            .session(authenticatedSession(fixture.actorId()))
                            .with(csrf()))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.invitationId").value(invitation.invitationId().toString()))
                    .andExpect(jsonPath("$.status").value("PENDING"))
                    .andExpect(jsonPath("$.deliveryStatus").value("QUEUED"));

            InvitationEmailOutbox queued = inTransaction(() -> outboxRepository
                    .findByInvitation_Id(invitation.invitationId())
                    .orElseThrow());
            assertEquals(InvitationEmailOutboxStatus.QUEUED, queued.getStatus());
            assertEquals(1, queued.getDeliveryGeneration());
            assertEquals(0, queued.getAttemptsInDeliveryGeneration());
            assertEquals(1, queued.getAttemptCount());
            assertArrayEquals(encryptedTokenBefore, queued.getTokenCiphertext());

            mockMvc.perform(post(resendPath)
                            .session(authenticatedSession(fixture.actorId()))
                            .with(csrf()))
                    .andExpect(status().isConflict());
            assertEquals(InvitationEmailOutboxStatus.QUEUED,
                    readOutboxState(invitation.invitationId()).status());
        }
    }

    @Test
    void memberCannotResendFailedInvitation() throws Exception {
        Fixture fixture = createFixture(MembershipRole.MEMBER);
        InvitationFixture invitation = createInvitationWithOutbox(
                fixture,
                "member-resend-" + UUID.randomUUID() + "@example.com",
                Instant.now().plusSeconds(3600)
        );
        markOutboxFailed(invitation.invitationId());

        mockMvc.perform(post(invitationPath(fixture.organizationId()) + "/"
                        + invitation.invitationId() + "/resend")
                        .session(authenticatedSession(fixture.actorId()))
                        .with(csrf()))
                .andExpect(status().isForbidden());
        assertEquals(InvitationEmailOutboxStatus.FAILED,
                readOutboxState(invitation.invitationId()).status());
    }

    @Test
    void resendDoesNotRevealForeignInvitations() throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        Fixture otherOrganization = createFixture(MembershipRole.OWNER);
        InvitationFixture foreignInvitation = createInvitationWithOutbox(
                otherOrganization,
                "foreign-resend-" + UUID.randomUUID() + "@example.com",
                Instant.now().plusSeconds(3600)
        );
        markOutboxFailed(foreignInvitation.invitationId());

        mockMvc.perform(post(invitationPath(fixture.organizationId()) + "/"
                        + foreignInvitation.invitationId() + "/resend")
                        .session(authenticatedSession(fixture.actorId()))
                        .with(csrf()))
                .andExpect(status().isNotFound());
        assertEquals(InvitationEmailOutboxStatus.FAILED,
                readOutboxState(foreignInvitation.invitationId()).status());
    }

    @Test
    void expiredOrRevokedInvitationCannotBeResent() throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        InvitationFixture expired = createInvitationWithOutbox(
                fixture,
                "expired-resend-" + UUID.randomUUID() + "@example.com",
                Instant.now().minusSeconds(30)
        );
        InvitationFixture revoked = createInvitationWithOutbox(
                fixture,
                "revoked-resend-" + UUID.randomUUID() + "@example.com",
                Instant.now().plusSeconds(3600)
        );
        markOutboxFailed(expired.invitationId());
        markOutboxFailed(revoked.invitationId());
        inTransaction(() -> {
            invitationRepository.findByIdAndOrganization_Id(
                    revoked.invitationId(),
                    fixture.organizationId()
            ).orElseThrow().revoke(Instant.now());
            return null;
        });

        for (InvitationFixture invitation : new InvitationFixture[]{expired, revoked}) {
            mockMvc.perform(post(invitationPath(fixture.organizationId()) + "/"
                            + invitation.invitationId() + "/resend")
                            .session(authenticatedSession(fixture.actorId()))
                            .with(csrf()))
                    .andExpect(status().isConflict());
            assertEquals(InvitationEmailOutboxStatus.FAILED,
                    readOutboxState(invitation.invitationId()).status());
        }
    }

    @Test
    void invitationListingIsScopedToRequestedOrganization() throws Exception {
        Fixture requestedOrganization = createFixture(MembershipRole.OWNER);
        Fixture otherOrganization = createFixture(MembershipRole.OWNER);
        createInvitationWithOutbox(
                requestedOrganization,
                "visible-" + UUID.randomUUID() + "@example.com",
                Instant.now().plusSeconds(3600)
        );
        createInvitationWithOutbox(
                otherOrganization,
                "hidden-" + UUID.randomUUID() + "@example.com",
                Instant.now().plusSeconds(3600)
        );

        mockMvc.perform(get(invitationPath(requestedOrganization.organizationId()))
                        .session(authenticatedSession(requestedOrganization.actorId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].email").value(org.hamcrest.Matchers.startsWith("visible-")));
    }

    @Test
    void listingKeepsDeliveryStatusNullWhenInvitationHasNoOutboxEntry() throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        createInvitation(
                fixture,
                "legacy-" + UUID.randomUUID() + "@example.com",
                Instant.now().plusSeconds(3600)
        );

        mockMvc.perform(get(invitationPath(fixture.organizationId()))
                        .session(authenticatedSession(fixture.actorId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].deliveryStatus")
                        .value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void listingExpiresPendingInvitationsAndCancelsTheirOutbox() throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        String unexpiredEmail = "z-pending-" + UUID.randomUUID() + "@example.com";
        InvitationFixture expired = createInvitationWithOutbox(
                fixture,
                "a-expired-" + UUID.randomUUID() + "@example.com",
                Instant.now().minusSeconds(30)
        );
        InvitationFixture previouslyExpired = createInvitationWithOutbox(
                fixture,
                "b-previously-expired-" + UUID.randomUUID() + "@example.com",
                Instant.now().minusSeconds(30)
        );
        inTransaction(() -> {
            invitationRepository.findByIdAndOrganization_Id(
                    previouslyExpired.invitationId(),
                    fixture.organizationId()
            ).orElseThrow().expire(Instant.now());
            return null;
        });
        createInvitationWithOutbox(
                fixture,
                unexpiredEmail,
                Instant.now().plusSeconds(3600)
        );

        mockMvc.perform(get(invitationPath(fixture.organizationId()))
                        .session(authenticatedSession(fixture.actorId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].status").value("EXPIRED"))
                .andExpect(jsonPath("$[0].deliveryStatus").value("CANCELLED"))
                .andExpect(jsonPath("$[1].status").value("EXPIRED"))
                .andExpect(jsonPath("$[1].deliveryStatus").value("CANCELLED"))
                .andExpect(jsonPath("$[2].status").value("PENDING"))
                .andExpect(jsonPath("$[2].deliveryStatus").value("QUEUED"));

        verify(organizationEmailLockService, never())
                .acquire(fixture.organizationId(), unexpiredEmail);

        OutboxState outboxState = readOutboxState(expired.invitationId());
        assertEquals(InvitationEmailOutboxStatus.CANCELLED, outboxState.status());
        assertNull(outboxState.tokenCiphertext());
        assertNull(outboxState.encryptionNonce());
        assertNull(outboxState.encryptionKeyId());
        assertEquals(
                InvitationEmailOutboxStatus.CANCELLED,
                readOutboxState(previouslyExpired.invitationId()).status()
        );
    }

    @Test
    void expiryPreservesSentAndFailedDeliveryStatuses() throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        InvitationFixture sent = createInvitationWithOutbox(
                fixture,
                "a-sent-" + UUID.randomUUID() + "@example.com",
                Instant.now().minusSeconds(30)
        );
        InvitationFixture failed = createInvitationWithOutbox(
                fixture,
                "b-failed-" + UUID.randomUUID() + "@example.com",
                Instant.now().minusSeconds(30)
        );
        inTransaction(() -> {
            Instant now = Instant.now();
            InvitationEmailOutbox sentOutbox = outboxRepository
                    .findByInvitation_Id(sent.invitationId())
                    .orElseThrow();
            sentOutbox.claim(now, now.plusSeconds(60));
            assertTrue(sentOutbox.markSent(1, now.plusSeconds(1), "provider-message-id"));

            InvitationEmailOutbox failedOutbox = outboxRepository
                    .findByInvitation_Id(failed.invitationId())
                    .orElseThrow();
            failedOutbox.claim(now, now.plusSeconds(60));
            assertTrue(failedOutbox.markFailed(1, now.plusSeconds(1)));
            return null;
        });

        mockMvc.perform(get(invitationPath(fixture.organizationId()))
                        .session(authenticatedSession(fixture.actorId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("EXPIRED"))
                .andExpect(jsonPath("$[0].deliveryStatus").value("SENT"))
                .andExpect(jsonPath("$[1].status").value("EXPIRED"))
                .andExpect(jsonPath("$[1].deliveryStatus").value("FAILED"));

        assertEquals(InvitationEmailOutboxStatus.SENT, readOutboxState(sent.invitationId()).status());
        assertEquals(InvitationEmailOutboxStatus.FAILED, readOutboxState(failed.invitationId()).status());
        assertNotNull(readOutboxState(failed.invitationId()).tokenCiphertext());
    }

    @Test
    void successfulRevocationCancelsEligibleDeliveryAndRepeatedRevocationConflicts()
            throws Exception {
        for (MembershipRole role : new MembershipRole[]{MembershipRole.OWNER, MembershipRole.ADMIN}) {
            Fixture fixture = createFixture(role);
            InvitationFixture invitation = createInvitationWithOutbox(
                    fixture,
                    "revoke-" + UUID.randomUUID() + "@example.com",
                    Instant.now().plusSeconds(3600)
            );
            String path = invitationPath(fixture.organizationId()) + "/" + invitation.invitationId();

            mockMvc.perform(delete(path)
                            .session(authenticatedSession(fixture.actorId()))
                            .with(csrf()))
                    .andExpect(status().isNoContent());
            mockMvc.perform(delete(path)
                            .session(authenticatedSession(fixture.actorId()))
                            .with(csrf()))
                    .andExpect(status().isConflict());

            OrganizationInvitation revoked = inTransaction(() -> invitationRepository
                    .findByIdAndOrganization_Id(invitation.invitationId(), fixture.organizationId())
                    .orElseThrow());
            assertEquals(OrganizationInvitationStatus.REVOKED, revoked.getStatus());
            OutboxState outboxState = readOutboxState(invitation.invitationId());
            assertEquals(InvitationEmailOutboxStatus.CANCELLED, outboxState.status());
            assertNull(outboxState.tokenCiphertext());
            assertNull(outboxState.encryptionNonce());
            assertNull(outboxState.encryptionKeyId());
        }
    }

    @Test
    void revocationReturnsNotFoundForMissingOrForeignInvitation() throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        Fixture otherOrganization = createFixture(MembershipRole.OWNER);
        InvitationFixture foreignInvitation = createInvitationWithOutbox(
                otherOrganization,
                "foreign-" + UUID.randomUUID() + "@example.com",
                Instant.now().plusSeconds(3600)
        );

        mockMvc.perform(delete(invitationPath(fixture.organizationId()) + "/" + UUID.randomUUID())
                        .session(authenticatedSession(fixture.actorId()))
                        .with(csrf()))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete(invitationPath(fixture.organizationId()) + "/"
                        + foreignInvitation.invitationId())
                        .session(authenticatedSession(fixture.actorId()))
                        .with(csrf()))
                .andExpect(status().isNotFound());

        OrganizationInvitation unchanged = inTransaction(() -> invitationRepository
                .findByIdAndOrganization_Id(foreignInvitation.invitationId(),
                        otherOrganization.organizationId())
                .orElseThrow());
        assertEquals(OrganizationInvitationStatus.PENDING, unchanged.getStatus());
    }

    @Test
    void acceptedInvitationCannotBeRevoked() throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        InvitationFixture invitation = createInvitationWithOutbox(
                fixture,
                "accepted-" + UUID.randomUUID() + "@example.com",
                Instant.now().plusSeconds(3600)
        );
        inTransaction(() -> {
            invitationRepository.findByIdAndOrganization_Id(
                    invitation.invitationId(),
                    fixture.organizationId()
            ).orElseThrow().accept(Instant.now());
            return null;
        });

        mockMvc.perform(delete(invitationPath(fixture.organizationId()) + "/"
                        + invitation.invitationId())
                        .session(authenticatedSession(fixture.actorId()))
                        .with(csrf()))
                .andExpect(status().isConflict());

        OrganizationInvitation unchanged = inTransaction(() -> invitationRepository
                .findByIdAndOrganization_Id(invitation.invitationId(), fixture.organizationId())
                .orElseThrow());
        assertEquals(OrganizationInvitationStatus.ACCEPTED, unchanged.getStatus());
    }

    @Test
    void acceptingInvitationCancelsEligibleEmailDelivery() {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        String email = "accept-cancel-" + UUID.randomUUID() + "@example.com";
        UUID inviteeId = createRegisteredUser(email);
        InvitationFixture invitation = createInvitationWithOutbox(
                fixture,
                email,
                Instant.now().plusSeconds(3600)
        );

        OrganizationInvitationAcceptanceService.AcceptanceOutcome outcome = withPrincipal(
                inviteeId,
                () -> acceptanceService.accept(invitation.rawToken())
        );

        assertEquals(
                OrganizationInvitationAcceptanceService.AcceptanceOutcome.ACCEPTED,
                outcome
        );
        OutboxState outboxState = readOutboxState(invitation.invitationId());
        assertEquals(InvitationEmailOutboxStatus.CANCELLED, outboxState.status());
        assertNull(outboxState.tokenCiphertext());
        assertNull(outboxState.encryptionNonce());
        assertNull(outboxState.encryptionKeyId());
    }

    @Test
    void acceptanceExpiryCancelsEligibleEmailDelivery() {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        String email = "accept-expired-" + UUID.randomUUID() + "@example.com";
        UUID inviteeId = createRegisteredUser(email);
        InvitationFixture invitation = createInvitationWithOutbox(
                fixture,
                email,
                Instant.now().minusSeconds(30)
        );

        OrganizationInvitationAcceptanceService.AcceptanceOutcome outcome = withPrincipal(
                inviteeId,
                () -> acceptanceService.accept(invitation.rawToken())
        );

        assertEquals(
                OrganizationInvitationAcceptanceService.AcceptanceOutcome.EXPIRED,
                outcome
        );
        OrganizationInvitation persisted = inTransaction(() -> invitationRepository
                .findByIdAndOrganization_Id(invitation.invitationId(), fixture.organizationId())
                .orElseThrow());
        assertEquals(OrganizationInvitationStatus.EXPIRED, persisted.getStatus());
        OutboxState outboxState = readOutboxState(invitation.invitationId());
        assertEquals(InvitationEmailOutboxStatus.CANCELLED, outboxState.status());
        assertNull(outboxState.tokenCiphertext());
        assertNull(outboxState.encryptionNonce());
        assertNull(outboxState.encryptionKeyId());
    }

    @Test
    void expiredRevocationCommitsExpiryAndOutboxCancellationBeforeReturningConflict()
            throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        InvitationFixture invitation = createInvitationWithOutbox(
                fixture,
                "expired-revoke-" + UUID.randomUUID() + "@example.com",
                Instant.now().minusSeconds(30)
        );

        mockMvc.perform(delete(invitationPath(fixture.organizationId()) + "/"
                        + invitation.invitationId())
                        .session(authenticatedSession(fixture.actorId()))
                        .with(csrf()))
                .andExpect(status().isConflict());

        OrganizationInvitation expired = inTransaction(() -> invitationRepository
                .findByIdAndOrganization_Id(invitation.invitationId(), fixture.organizationId())
                .orElseThrow());
        assertEquals(OrganizationInvitationStatus.EXPIRED, expired.getStatus());
        OutboxState outboxState = readOutboxState(invitation.invitationId());
        assertEquals(InvitationEmailOutboxStatus.CANCELLED, outboxState.status());
        assertNull(outboxState.tokenCiphertext());
        assertNull(outboxState.encryptionNonce());
        assertNull(outboxState.encryptionKeyId());
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void concurrentAcceptanceAndRevocationSerializeOnOrganizationEmailLock() throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        String email = "accept-revoke-" + UUID.randomUUID() + "@example.com";
        UUID inviteeId = createRegisteredUser(email);
        InvitationFixture invitation = createInvitationWithOutbox(
                fixture,
                email,
                Instant.now().plusSeconds(3600)
        );
        CountDownLatch start = new CountDownLatch(1);

        try (PostgreSqlAdvisoryLockTestSupport.Race race =
                     new PostgreSqlAdvisoryLockTestSupport.Race(start)) {
            Future<Boolean> revoke = race.submit(() -> {
                awaitStart(start);
                setAuthenticatedPrincipal(fixture.actorId());
                try {
                    return invitationService.revokeInvitation(
                            fixture.organizationId(),
                            invitation.invitationId()
                    );
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            Future<Boolean> accept = race.submit(() -> {
                awaitStart(start);
                setAuthenticatedPrincipal(inviteeId);
                try {
                    return acceptanceService.accept(invitation.rawToken())
                            == OrganizationInvitationAcceptanceService.AcceptanceOutcome.ACCEPTED;
                } catch (TenantResourceNotFoundException unavailableAfterConcurrentRevocation) {
                    // A revoked token is reported as unavailable by lockAndValidate().
                    return false;
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            start.countDown();

            boolean revoked = revoke.get(30, TimeUnit.SECONDS);
            boolean accepted = accept.get(30, TimeUnit.SECONDS);
            assertTrue(revoked ^ accepted);

            OrganizationInvitation persisted = inTransaction(() -> invitationRepository
                    .findByIdAndOrganization_Id(invitation.invitationId(), fixture.organizationId())
                    .orElseThrow());
            assertEquals(
                    revoked ? OrganizationInvitationStatus.REVOKED : OrganizationInvitationStatus.ACCEPTED,
                    persisted.getStatus()
            );
        }
    }

    @Test
    void invitationEndpointRequiresAuthentication() throws Exception {
        UUID organizationId = UUID.randomUUID();
        mockMvc.perform(post(invitationPath(organizationId))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", "invitee@example.com"))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void callerCannotCreateInvitationForAnotherOrganization() throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        UUID otherOrganizationId = createOrganizationWithoutActor();
        mockMvc.perform(post(invitationPath(otherOrganizationId))
                        .session(authenticatedSession(fixture.actorId()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", "invitee@example.com"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void rejectsInvitationForExistingActiveMember() throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        UUID targetUserId = createUserAndMembership(fixture, MembershipStatus.ACTIVE);
        String email = userEmail(targetUserId);

        mockMvc.perform(post(invitationPath(fixture.organizationId()))
                        .session(authenticatedSession(fixture.actorId()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email))))
                .andExpect(status().isConflict());
    }

    @Test
    void rejectsDuplicateUnexpiredPendingInvitation() throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        String email = "duplicate-" + UUID.randomUUID() + "@example.com";
        createInvitation(fixture, email, Instant.now().plusSeconds(3600));

        mockMvc.perform(post(invitationPath(fixture.organizationId()))
                        .session(authenticatedSession(fixture.actorId()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(
                        "A pending invitation already exists for this email"));
    }

    @Test
    void expiresAndReplacesExpiredPendingInvitation() throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        String email = "expired-" + UUID.randomUUID() + "@example.com";
        InvitationFixture oldInvitation = createInvitationWithOutbox(
                fixture,
                email,
                Instant.now().minusSeconds(30)
        );

        String body = mockMvc.perform(post(invitationPath(fixture.organizationId()))
                        .session(authenticatedSession(fixture.actorId()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        OrganizationInvitationResponse replacement = objectMapper.readValue(
                body,
                OrganizationInvitationResponse.class
        );

        inTransaction(() -> {
            OrganizationInvitation persistedOldInvitation = invitationRepository
                    .findByIdAndOrganization_Id(
                            oldInvitation.invitationId(),
                            fixture.organizationId()
                    )
                    .orElseThrow();
            assertEquals(OrganizationInvitationStatus.EXPIRED, persistedOldInvitation.getStatus());
            assertNotNull(invitationRepository.findByIdAndOrganization_Id(
                    replacement.invitationId(), fixture.organizationId()).orElse(null));
            return null;
        });
        OutboxState outboxState = readOutboxState(oldInvitation.invitationId());
        assertEquals(InvitationEmailOutboxStatus.CANCELLED, outboxState.status());
        assertNull(outboxState.tokenCiphertext());
        assertNull(outboxState.encryptionNonce());
        assertNull(outboxState.encryptionKeyId());
    }

    @Test
    void responseDoesNotExposeTokenOrEncryptionMaterial() throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        String email = "safe-" + UUID.randomUUID() + "@example.com";
        String response = mockMvc.perform(post(invitationPath(fixture.organizationId()))
                        .session(authenticatedSession(fixture.actorId()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        OrganizationInvitationResponse created = objectMapper.readValue(
                response,
                OrganizationInvitationResponse.class
        );
        InvitationEmailOutbox outbox = inTransaction(() -> outboxRepository
                .findByInvitation_Id(created.invitationId())
                .orElseThrow());
        OrganizationInvitation invitation = inTransaction(() -> invitationRepository
                .findByIdAndOrganization_Id(created.invitationId(), fixture.organizationId())
                .orElseThrow());
        String rawToken = encryptionService.decrypt(
                outbox.getEncryptionContext(),
                outbox.getEncryptionKeyId(),
                outbox.getEncryptionNonce(),
                outbox.getTokenCiphertext()
        );

        assertFalse(response.contains(rawToken));
        assertFalse(response.contains(invitation.getTokenHash()));
        assertFalse(response.contains("tokenHash"));
        assertFalse(response.contains("tokenCiphertext"));
        assertFalse(response.contains("encryptionNonce"));
        assertFalse(response.contains("encryptionKeyId"));
        assertFalse(response.contains("test-key-v1"));
        assertFalse(response.contains(Arrays.toString(outbox.getEncryptionNonce())));
        assertFalse(response.contains(Arrays.toString(outbox.getTokenCiphertext())));
    }

    @Test
    void encryptionFailureRollsBackInvitationAndOutbox() throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        String email = "rollback-" + UUID.randomUUID() + "@example.com";
        doThrow(new IllegalStateException("encryption unavailable"))
                .when(encryptionService)
                .encrypt(any(InvitationEncryptionContext.class), anyString());

        setAuthenticatedPrincipal(fixture.actorId());
        try {
            assertThrows(IllegalStateException.class,
                    () -> invitationService.createInvitation(fixture.organizationId(), email));
        } finally {
            SecurityContextHolder.clearContext();
        }

        long invitationCount = inTransaction(() -> entityManager.createQuery("""
                        select count(invitation)
                        from OrganizationInvitation invitation
                        where invitation.organization.id = :organizationId
                          and invitation.emailNormalized = :email
                        """, Long.class)
                .setParameter("organizationId", fixture.organizationId())
                .setParameter("email", email)
                .getSingleResult());
        assertEquals(0L, invitationCount);
        long outboxCount = inTransaction(() -> entityManager.createQuery("""
                        select count(outbox)
                        from InvitationEmailOutbox outbox
                        where outbox.invitation.organization.id = :organizationId
                          and outbox.invitation.emailNormalized = :email
                        """, Long.class)
                .setParameter("organizationId", fixture.organizationId())
                .setParameter("email", email)
                .getSingleResult());
        assertEquals(0L, outboxCount);
    }

    @Test
    @Timeout(value = 150, unit = TimeUnit.SECONDS)
    void concurrentDuplicateRequestsPersistOnlyOneInvitationAndOutbox() throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        String email = "race-" + UUID.randomUUID() + "@example.com";
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch firstLockAcquired = new CountDownLatch(1);
        CountDownLatch secondBackendCaptured = new CountDownLatch(1);
        CountDownLatch allowFirstToProceed = new CountDownLatch(1);
        AtomicInteger lockCalls = new AtomicInteger();
        AtomicInteger holderBackendPid = new AtomicInteger();
        AtomicInteger waiterBackendPid = new AtomicInteger();
        PostgreSqlAdvisoryLockTestSupport.Race race = new PostgreSqlAdvisoryLockTestSupport.Race(
                ready, start, firstLockAcquired, secondBackendCaptured, allowFirstToProceed);
        doAnswer(invocation -> {
            int call = lockCalls.incrementAndGet();
            if (call == 1) {
                invocation.callRealMethod();
                holderBackendPid.set(PostgreSqlAdvisoryLockTestSupport
                        .currentTransactionBackendPid(jdbcTemplate, dataSource));
                firstLockAcquired.countDown();
                allowFirstToProceed.await();
                return null;
            }
            // Arrival order is not lock order: request the lock only after the holder has it.
            if (!firstLockAcquired.await(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Holder did not acquire the advisory lock");
            }
            int backendPid = PostgreSqlAdvisoryLockTestSupport
                    .currentTransactionBackendPid(jdbcTemplate, dataSource);
            waiterBackendPid.set(backendPid);
            secondBackendCaptured.countDown();
            invocation.callRealMethod();
            int backendPidAfterLock = PostgreSqlAdvisoryLockTestSupport
                    .currentTransactionBackendPid(jdbcTemplate, dataSource);
            if (backendPid != backendPidAfterLock) {
                throw new IllegalStateException("Waiter backend PID changed during transaction");
            }
            return null;
        }).when(organizationEmailLockService).acquire(fixture.organizationId(), email);
        try (race) {
            Future<Boolean> first = race.submit(() -> createConcurrently(
                    fixture, fixture.actorId(), email, ready, start));
            Future<Boolean> second = race.submit(() -> createConcurrently(
                    fixture, fixture.alternateActorId(), email, ready, start));
            race.await(ready, 10, TimeUnit.SECONDS, "both invitation workers to become ready");
            start.countDown();
            race.await(firstLockAcquired, 15, TimeUnit.SECONDS, "first transaction to acquire the lock");
            race.await(secondBackendCaptured, 15, TimeUnit.SECONDS, "waiter transaction backend PID");
            PostgreSqlAdvisoryLockTestSupport.awaitSameAdvisoryLockWait(
                    jdbcTemplate,
                    holderBackendPid.get(),
                    waiterBackendPid.get(),
                    java.time.Duration.ofSeconds(15)
            );
            allowFirstToProceed.countDown();

            boolean firstCreated = first.get(30, TimeUnit.SECONDS);
            boolean secondCreated = second.get(30, TimeUnit.SECONDS);
            assertTrue(firstCreated ^ secondCreated);

            long invitationCount = inTransaction(() -> entityManager.createQuery("""
                            select count(invitation)
                            from OrganizationInvitation invitation
                            where invitation.organization.id = :organizationId
                              and invitation.emailNormalized = :email
                              and invitation.status = :status
                            """, Long.class)
                    .setParameter("organizationId", fixture.organizationId())
                    .setParameter("email", email)
                    .setParameter("status", OrganizationInvitationStatus.PENDING)
                    .getSingleResult());
            long outboxCount = inTransaction(() -> entityManager.createQuery("""
                            select count(outbox)
                            from InvitationEmailOutbox outbox
                            where outbox.invitation.emailNormalized = :email
                              and outbox.invitation.organization.id = :organizationId
                            """, Long.class)
                    .setParameter("organizationId", fixture.organizationId())
                    .setParameter("email", email)
                    .getSingleResult());
            assertEquals(1L, invitationCount);
            assertEquals(1L, outboxCount);
        }
    }

    @Test
    @Timeout(value = 150, unit = TimeUnit.SECONDS)
    void invitationFirstThenConcurrentDirectAdditionLeavesOnlyInvitation() throws Exception {
        assertCrossFlowRaceLeavesOneResource(Operation.INVITATION_FIRST);
    }

    @Test
    @Timeout(value = 150, unit = TimeUnit.SECONDS)
    void directAdditionFirstThenConcurrentInvitationLeavesOnlyMembership() throws Exception {
        assertCrossFlowRaceLeavesOneResource(Operation.MEMBERSHIP_FIRST);
    }

    @Test
    void sameEmailInDifferentOrganizationsUsesIndependentLocks() throws Exception {
        Fixture firstOrganization = createFixture(MembershipRole.OWNER);
        Fixture secondOrganization = createFixture(MembershipRole.OWNER);
        String email = "shared-" + UUID.randomUUID() + "@example.com";
        createRegisteredUser(email);
        CountDownLatch bothLocksAcquired = new CountDownLatch(2);
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            bothLocksAcquired.countDown();
            if (!bothLocksAcquired.await(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Independent organization locks blocked each other");
            }
            return result;
        }).when(organizationEmailLockService).acquire(any(UUID.class), eq(email));

        runConcurrently(
                () -> withPrincipal(firstOrganization.actorId(), () ->
                        membershipService.addMember(firstOrganization.organizationId(), email)),
                () -> withPrincipal(secondOrganization.actorId(), () ->
                        invitationService.createInvitation(secondOrganization.organizationId(), email))
        );
    }

    @Test
    void differentEmailsInSameOrganizationUseIndependentLocks() throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        String memberEmail = "member-" + UUID.randomUUID() + "@example.com";
        String inviteEmail = "invite-" + UUID.randomUUID() + "@example.com";
        createRegisteredUser(memberEmail);
        createRegisteredUser(inviteEmail);
        CountDownLatch bothLocksAcquired = new CountDownLatch(2);
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            bothLocksAcquired.countDown();
            if (!bothLocksAcquired.await(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Independent email locks blocked each other");
            }
            return result;
        }).when(organizationEmailLockService).acquire(
                org.mockito.ArgumentMatchers.eq(fixture.organizationId()),
                anyString()
        );

        runConcurrently(
                () -> withPrincipal(fixture.actorId(), () ->
                        membershipService.addMember(fixture.organizationId(), memberEmail)),
                () -> withPrincipal(fixture.alternateActorId(), () ->
                        invitationService.createInvitation(fixture.organizationId(), inviteEmail))
        );
    }

    @Test
    void expiredPendingInvitationDoesNotBlockDirectMemberAddition() {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        String email = "expired-add-" + UUID.randomUUID() + "@example.com";
        createRegisteredUser(email);
        UUID oldInvitationId = createInvitation(fixture, email, Instant.now().minusSeconds(5));

        Membership created = withPrincipal(fixture.actorId(), () ->
                membershipService.addMember(fixture.organizationId(), email));

        assertEquals(MembershipRole.MEMBER, created.getRole());
        inTransaction(() -> {
            OrganizationInvitation expired = invitationRepository
                    .findByIdAndOrganization_Id(oldInvitationId, fixture.organizationId())
                    .orElseThrow();
            assertEquals(OrganizationInvitationStatus.EXPIRED, expired.getStatus());
            return null;
        });
    }

    private void assertCrossFlowRaceLeavesOneResource(Operation firstOperation) throws Exception {
        Fixture fixture = createFixture(MembershipRole.OWNER);
        String email = "cross-flow-" + UUID.randomUUID() + "@example.com";
        createRegisteredUser(email);
        CountDownLatch firstLockAcquired = new CountDownLatch(1);
        CountDownLatch secondBackendCaptured = new CountDownLatch(1);
        CountDownLatch allowFirstToProceed = new CountDownLatch(1);
        AtomicInteger lockCalls = new AtomicInteger();
        AtomicInteger holderBackendPid = new AtomicInteger();
        AtomicInteger waiterBackendPid = new AtomicInteger();
        doAnswer(invocation -> {
            if (lockCalls.incrementAndGet() == 1) {
                invocation.callRealMethod();
                holderBackendPid.set(PostgreSqlAdvisoryLockTestSupport
                        .currentTransactionBackendPid(jdbcTemplate, dataSource));
                firstLockAcquired.countDown();
                allowFirstToProceed.await();
                return null;
            }
            int backendPid = PostgreSqlAdvisoryLockTestSupport
                    .currentTransactionBackendPid(jdbcTemplate, dataSource);
            waiterBackendPid.set(backendPid);
            secondBackendCaptured.countDown();
            invocation.callRealMethod();
            int backendPidAfterLock = PostgreSqlAdvisoryLockTestSupport
                    .currentTransactionBackendPid(jdbcTemplate, dataSource);
            if (backendPid != backendPidAfterLock) {
                throw new IllegalStateException("Waiter backend PID changed during transaction");
            }
            return null;
        }).when(organizationEmailLockService).acquire(
                fixture.organizationId(),
                EmailNormalizer.normalize(email)
        );

        String invitationEmail = email.toUpperCase(Locale.ROOT);
        String membershipEmail = " " + email + " ";
        java.util.concurrent.Callable<Integer> invitation = () ->
                invitationRequest(fixture, fixture.actorId(), invitationEmail);
        java.util.concurrent.Callable<Integer> membership = () ->
                memberAdditionRequest(fixture, fixture.alternateActorId(), membershipEmail);
        java.util.concurrent.Callable<Integer> first = firstOperation == Operation.INVITATION_FIRST
                ? invitation : membership;
        java.util.concurrent.Callable<Integer> second = firstOperation == Operation.INVITATION_FIRST
                ? membership : invitation;

        PostgreSqlAdvisoryLockTestSupport.Race race = new PostgreSqlAdvisoryLockTestSupport.Race(
                firstLockAcquired, secondBackendCaptured, allowFirstToProceed);
        try (race) {
            Future<Integer> firstResult = race.submit(first);
            race.await(firstLockAcquired, 15, TimeUnit.SECONDS, "first transaction to acquire the lock");
            Future<Integer> secondResult = race.submit(second);
            race.await(secondBackendCaptured, 15, TimeUnit.SECONDS, "waiter transaction backend PID");
            PostgreSqlAdvisoryLockTestSupport.awaitSameAdvisoryLockWait(
                    jdbcTemplate,
                    holderBackendPid.get(),
                    waiterBackendPid.get(),
                    java.time.Duration.ofSeconds(15)
            );
            allowFirstToProceed.countDown();
            assertEquals(201, firstResult.get(30, TimeUnit.SECONDS));
            assertEquals(409, secondResult.get(30, TimeUnit.SECONDS));

            long activeMembershipCount = inTransaction(() -> entityManager.createQuery("""
                            select count(membership)
                            from Membership membership
                            where membership.organization.id = :organizationId
                              and membership.user.email = :email
                              and membership.status = :status
                            """, Long.class)
                    .setParameter("organizationId", fixture.organizationId())
                    .setParameter("email", email)
                    .setParameter("status", MembershipStatus.ACTIVE)
                    .getSingleResult());
            long pendingInvitationCount = inTransaction(() -> entityManager.createQuery("""
                            select count(invitation)
                            from OrganizationInvitation invitation
                            where invitation.organization.id = :organizationId
                              and invitation.emailNormalized = :email
                              and invitation.status = :status
                            """, Long.class)
                    .setParameter("organizationId", fixture.organizationId())
                    .setParameter("email", email)
                    .setParameter("status", OrganizationInvitationStatus.PENDING)
                    .getSingleResult());
            assertEquals(firstOperation == Operation.MEMBERSHIP_FIRST ? 1L : 0L,
                    activeMembershipCount);
            assertEquals(firstOperation == Operation.INVITATION_FIRST ? 1L : 0L,
                    pendingInvitationCount);
            assertEquals(1L, activeMembershipCount + pendingInvitationCount);
        }
    }

    private int invitationRequest(Fixture fixture, UUID actorId, String email) throws Exception {
        return mockMvc.perform(post(invitationPath(fixture.organizationId()))
                        .session(authenticatedSession(actorId))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email))))
                .andReturn().getResponse().getStatus();
    }

    private int memberAdditionRequest(Fixture fixture, UUID actorId, String email) throws Exception {
        return mockMvc.perform(post("/api/v1/organizations/" + fixture.organizationId() + "/members")
                        .session(authenticatedSession(actorId))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email))))
                .andReturn().getResponse().getStatus();
    }

    private void runConcurrently(
            java.util.concurrent.Callable<?> first,
            java.util.concurrent.Callable<?> second
    ) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (PostgreSqlAdvisoryLockTestSupport.Race race =
                     new PostgreSqlAdvisoryLockTestSupport.Race(start)) {
            Future<?> firstResult = race.submit(() -> {
                awaitStart(start);
                return first.call();
            });
            Future<?> secondResult = race.submit(() -> {
                awaitStart(start);
                return second.call();
            });
            start.countDown();
            assertNotNull(firstResult.get(30, TimeUnit.SECONDS));
            assertNotNull(secondResult.get(30, TimeUnit.SECONDS));
        }
    }

    private static void awaitStart(CountDownLatch start) {
        try {
            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Concurrent workflow start timed out");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Concurrent workflow interrupted", exception);
        }
    }

    private <T> T withPrincipal(UUID userId, java.util.concurrent.Callable<T> operation) {
        setAuthenticatedPrincipal(userId);
        try {
            return operation.call();
        } catch (com.teamos.membership.exception.MembershipConflictException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private UUID createRegisteredUser(String email) {
        return inTransaction(() -> {
            User user = User.createForRegistration(email, "hash");
            entityManager.persist(user);
            entityManager.flush();
            return user.getId();
        });
    }

    private boolean createConcurrently(
            Fixture fixture,
            UUID actorId,
            String email,
            CountDownLatch ready,
            CountDownLatch start
    ) {
        setAuthenticatedPrincipal(actorId);
        ready.countDown();
        try {
            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Concurrent invitation start timed out");
            }
            invitationService.createInvitation(fixture.organizationId(), email);
            return true;
        } catch (com.teamos.membership.exception.MembershipConflictException exception) {
            return false;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Concurrent invitation request interrupted", exception);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private Fixture createFixture(MembershipRole role) {
        return inTransaction(() -> {
            String suffix = UUID.randomUUID().toString();
            User actor = User.createForRegistration("actor-" + suffix + "@example.com", "hash");
            User alternateActor = User.createForRegistration(
                    "alternate-actor-" + suffix + "@example.com", "hash");
            Organization organization = Organization.createActive(
                    "Invitation organization " + suffix,
                    "invitation-" + suffix
            );
            entityManager.persist(actor);
            entityManager.persist(alternateActor);
            entityManager.persist(organization);
            entityManager.persist(role == MembershipRole.OWNER
                    ? Membership.createOwner(actor, organization)
                    : createMembership(actor, organization, role));
            entityManager.persist(createMembership(
                    alternateActor,
                    organization,
                    role == MembershipRole.OWNER ? MembershipRole.ADMIN : MembershipRole.OWNER
            ));
            entityManager.flush();
            return new Fixture(actor.getId(), alternateActor.getId(), organization.getId());
        });
    }

    private UUID createOrganizationWithoutActor() {
        return inTransaction(() -> {
            Organization organization = Organization.createActive(
                    "Other invitation organization",
                    "other-invitation-" + UUID.randomUUID()
            );
            entityManager.persist(organization);
            entityManager.flush();
            return organization.getId();
        });
    }

    private UUID createUserAndMembership(Fixture fixture, MembershipStatus status) {
        return inTransaction(() -> {
            User user = User.createForRegistration(
                    "member-" + UUID.randomUUID() + "@example.com",
                    "hash"
            );
            entityManager.persist(user);
            Membership membership = createMembership(
                    user,
                    entityManager.getReference(Organization.class, fixture.organizationId()),
                    MembershipRole.MEMBER
            );
            org.springframework.test.util.ReflectionTestUtils.setField(membership, "status", status);
            entityManager.persist(membership);
            entityManager.flush();
            return user.getId();
        });
    }

    private String userEmail(UUID userId) {
        return inTransaction(() -> entityManager.find(User.class, userId).getEmail());
    }

    private UUID createInvitation(Fixture fixture, String email, Instant expiresAt) {
        return inTransaction(() -> {
            OrganizationInvitationTokenService.GeneratedToken token = tokenService.generate();
            OrganizationInvitation invitation = OrganizationInvitation.create(
                    entityManager.getReference(Organization.class, fixture.organizationId()),
                    entityManager.getReference(User.class, fixture.actorId()),
                    email,
                    token.tokenHash(),
                    expiresAt
            );
            entityManager.persist(invitation);
            entityManager.flush();
            return invitation.getId();
        });
    }

    private InvitationFixture createInvitationWithOutbox(
            Fixture fixture,
            String email,
            Instant expiresAt
    ) {
        return inTransaction(() -> {
            OrganizationInvitationTokenService.GeneratedToken token = tokenService.generate();
            OrganizationInvitation invitation = OrganizationInvitation.create(
                    entityManager.getReference(Organization.class, fixture.organizationId()),
                    entityManager.getReference(User.class, fixture.actorId()),
                    email,
                    token.tokenHash(),
                    expiresAt
            );
            entityManager.persist(invitation);
            entityManager.flush();

            InvitationEncryptionContext context = new InvitationEncryptionContext(
                    UUID.randomUUID(),
                    invitation.getId()
            );
            InvitationEmailOutbox outbox = InvitationEmailOutbox.queued(
                    context,
                    invitation,
                    encryptionService.encrypt(context, token.rawToken()),
                    Instant.now()
            );
            outboxRepository.save(outbox);
            entityManager.flush();
            return new InvitationFixture(invitation.getId(), token.rawToken());
        });
    }

    private void markOutboxFailed(UUID invitationId) {
        inTransaction(() -> {
            InvitationEmailOutbox outbox = outboxRepository
                    .findByInvitation_Id(invitationId)
                    .orElseThrow();
            Instant now = Instant.now();
            outbox.claim(now, now.plusSeconds(60));
            assertTrue(outbox.markFailed(outbox.getAttemptCount(), now.plusSeconds(1)));
            return null;
        });
    }

    private OutboxState readOutboxState(UUID invitationId) {
        return inTransaction(() -> {
            InvitationEmailOutbox outbox = outboxRepository
                    .findByInvitation_Id(invitationId)
                    .orElseThrow();
            return new OutboxState(
                    outbox.getStatus(),
                    outbox.getTokenCiphertext(),
                    outbox.getEncryptionNonce(),
                    outbox.getEncryptionKeyId()
            );
        });
    }

    private Membership createMembership(User user, Organization organization, MembershipRole role) {
        Membership membership = org.springframework.beans.BeanUtils.instantiateClass(Membership.class);
        org.springframework.test.util.ReflectionTestUtils.setField(membership, "user", user);
        org.springframework.test.util.ReflectionTestUtils.setField(membership, "organization", organization);
        org.springframework.test.util.ReflectionTestUtils.setField(membership, "role", role);
        org.springframework.test.util.ReflectionTestUtils.setField(
                membership,
                "status",
                MembershipStatus.ACTIVE
        );
        return membership;
    }

    private <T> T inTransaction(java.util.concurrent.Callable<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            try {
                return work.call();
            } catch (RuntimeException exception) {
                throw exception;
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        });
    }

    private MockHttpSession authenticatedSession(UUID userId) {
        TeamOsPrincipal principal = new TeamOsPrincipal(userId, "session-user@example.com", null);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        ));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        return session;
    }

    private void setAuthenticatedPrincipal(UUID userId) {
        TeamOsPrincipal principal = new TeamOsPrincipal(userId, "actor@example.com", null);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        ));
        SecurityContextHolder.setContext(context);
    }

    private enum Operation {
        INVITATION_FIRST,
        MEMBERSHIP_FIRST
    }

    private String invitationPath(UUID organizationId) {
        return "/api/v1/organizations/" + organizationId + "/invitations";
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private record Fixture(UUID actorId, UUID alternateActorId, UUID organizationId) {
    }

    private record InvitationFixture(UUID invitationId, String rawToken) {
    }

    private record OutboxState(
            InvitationEmailOutboxStatus status,
            byte[] tokenCiphertext,
            byte[] encryptionNonce,
            String encryptionKeyId
    ) {
    }
}

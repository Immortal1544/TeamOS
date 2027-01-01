package com.teamos.membership.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.dto.InvitationAcceptanceRequest;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.membership.entity.OrganizationInvitation;
import com.teamos.membership.entity.OrganizationInvitationStatus;
import com.teamos.membership.exception.MembershipConflictException;
import com.teamos.membership.repository.MembershipRepository;
import com.teamos.membership.repository.OrganizationInvitationRepository;
import com.teamos.membership.service.MembershipService;
import com.teamos.membership.service.OrganizationEmailLockService;
import com.teamos.membership.service.OrganizationInvitationAcceptanceService;
import com.teamos.membership.service.OrganizationInvitationTokenService;
import com.teamos.membership.support.PostgreSqlAdvisoryLockTestSupport;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.security.TeamOsPrincipal;
import com.teamos.user.entity.EmailVerificationSource;
import com.teamos.user.entity.User;
import com.teamos.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@TestPropertySource(properties = {
        "teamos.invitations.encryption.active-key-id=test-key-v1",
        "teamos.invitations.encryption.active-key-base64=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
class InvitationAcceptanceControllerIntegrationTest {

    private static final String ACCEPT_PATH = "/api/v1/invitations/accept";

    private final WebApplicationContext applicationContext;
    private final ObjectMapper objectMapper;
    private final EntityManager entityManager;
    private final PlatformTransactionManager transactionManager;
    private final OrganizationInvitationTokenService tokenService;
    private final OrganizationInvitationAcceptanceService acceptanceService;
    private final MembershipService membershipService;
    private final List<Fixture> fixtures = new ArrayList<>();

    @MockitoSpyBean
    private OrganizationEmailLockService organizationEmailLockService;

    @MockitoSpyBean
    private MembershipRepository membershipRepository;

    @MockitoSpyBean
    private OrganizationInvitationRepository invitationRepository;

    @MockitoSpyBean
    private UserRepository userRepository;

    private MockMvc mockMvc;

    @Autowired
    InvitationAcceptanceControllerIntegrationTest(
            WebApplicationContext applicationContext,
            ObjectMapper objectMapper,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager,
            OrganizationInvitationTokenService tokenService,
            OrganizationInvitationAcceptanceService acceptanceService,
            MembershipService membershipService
    ) {
        this.applicationContext = applicationContext;
        this.objectMapper = objectMapper;
        this.entityManager = entityManager;
        this.transactionManager = transactionManager;
        this.tokenService = tokenService;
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
    void cleanUp() {
        SecurityContextHolder.clearContext();
        reset(organizationEmailLockService, membershipRepository, invitationRepository, userRepository);
        inTransaction(() -> {
            for (Fixture fixture : List.copyOf(fixtures)) {
                entityManager.createQuery("""
                                delete from Membership membership
                                where membership.organization.id = :organizationId
                                """)
                        .setParameter("organizationId", fixture.organizationId())
                        .executeUpdate();
                entityManager.createQuery("""
                                delete from OrganizationInvitation invitation
                                where invitation.id = :invitationId
                                """)
                        .setParameter("invitationId", fixture.invitationId())
                        .executeUpdate();
                entityManager.createQuery("""
                                delete from Organization organization
                                where organization.id = :organizationId
                                """)
                        .setParameter("organizationId", fixture.organizationId())
                        .executeUpdate();
                entityManager.createQuery("""
                                delete from User user
                                where user.id in :userIds
                                """)
                        .setParameter("userIds", List.of(
                                fixture.ownerId(),
                                fixture.invitedUserId(),
                                fixture.otherUserId()
                        ))
                        .executeUpdate();
            }
            return null;
        });
        fixtures.clear();
    }

    @Test
    void validAcceptanceCreatesMemberAndReturnsNoSensitiveResponseBody() throws Exception {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                null
        );

        String responseBody = mockMvc.perform(acceptRequest(fixture.rawToken())
                        .session(authenticatedSession(fixture.invitedUserId()))
                        .with(csrf()))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertTrue(responseBody.isEmpty());
        assertEquals(OrganizationInvitationStatus.ACCEPTED, invitationStatus(fixture));
        Membership member = membership(fixture).orElseThrow();
        assertEquals(MembershipRole.MEMBER, member.getRole());
        assertEquals(MembershipStatus.ACTIVE, member.getStatus());
        User invited = user(fixture.invitedUserId());
        assertEquals(EmailVerificationSource.INVITATION, invited.getEmailVerificationSource());
        assertNotNull(invited.getEmailVerifiedAt());
        assertUnverified(fixture.ownerId());
        assertUnverified(fixture.otherUserId());
    }

    @Test
    void acceptanceKeepsExistingVerificationMetadata() {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                null
        );
        Instant originallyVerifiedAt = Instant.parse("2020-01-01T00:00:00Z");
        inTransaction(() -> userRepository.markEmailVerifiedIfUnverified(
                fixture.invitedUserId(),
                originallyVerifiedAt,
                EmailVerificationSource.GRANDFATHERED,
                originallyVerifiedAt
        ));

        asAuthenticated(
                fixture.invitedUserId(),
                () -> acceptanceService.accept(fixture.rawToken())
        );

        assertEquals(OrganizationInvitationStatus.ACCEPTED, invitationStatus(fixture));
        User invited = user(fixture.invitedUserId());
        assertEquals(originallyVerifiedAt, invited.getEmailVerifiedAt());
        assertEquals(EmailVerificationSource.GRANDFATHERED, invited.getEmailVerificationSource());
        assertEquals(originallyVerifiedAt, invited.getUpdatedAt());
    }

    @Test
    void verificationFailureRollsBackMembershipAndInvitationAcceptance() {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                null
        );
        doThrow(new IllegalStateException("Simulated verification failure"))
                .when(userRepository)
                .markEmailVerifiedIfUnverified(any(), any(), any(), any());

        assertThrows(
                IllegalStateException.class,
                () -> asAuthenticated(
                        fixture.invitedUserId(),
                        () -> acceptanceService.accept(fixture.rawToken())
                )
        );

        assertEquals(OrganizationInvitationStatus.PENDING, invitationStatus(fixture));
        assertTrue(membership(fixture).isEmpty());
        assertUnverified(fixture.invitedUserId());
    }

    @Test
    @Timeout(value = 150, unit = TimeUnit.SECONDS)
    void concurrentAcceptancesForOneUserKeepTheFirstVerification() throws Exception {
        Fixture first = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                null
        );
        Fixture second = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                null
        );
        inTransaction(() -> entityManager.createQuery("""
                        update OrganizationInvitation invitation
                        set invitation.emailNormalized = :email
                        where invitation.id = :invitationId
                        """)
                .setParameter("email", first.email())
                .setParameter("invitationId", second.invitationId())
                .executeUpdate());
        // The shared user also joins the second organization, so that one is cleaned up first.
        fixtures.remove(second);
        fixtures.add(0, second);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            // The first acceptance stays uncommitted, holding the user row, until the
            // second one is demonstrably blocked behind it.
            var waiting = inTransaction(() -> {
                int holderPid = PostgreSqlAdvisoryLockTestSupport
                        .currentTransactionBackendPid(jdbcTemplate(), dataSource());
                asAuthenticated(
                        first.invitedUserId(),
                        () -> acceptanceService.accept(first.rawToken())
                );
                Instant firstVerifiedAt = entityManager.createQuery(
                                "select u.emailVerifiedAt from User u where u.id = :id",
                                Instant.class
                        )
                        .setParameter("id", first.invitedUserId())
                        .getSingleResult();
                Future<String> secondOutcome = executor.submit(
                        () -> acceptAs(first.invitedUserId(), second.rawToken())
                );
                awaitBackendBlockedBy(holderPid);
                return Map.entry(firstVerifiedAt, secondOutcome);
            });

            assertEquals("ACCEPTED", waiting.getValue().get(30, TimeUnit.SECONDS));
            assertEquals(OrganizationInvitationStatus.ACCEPTED, invitationStatus(first));
            assertEquals(OrganizationInvitationStatus.ACCEPTED, invitationStatus(second));
            assertEquals(waiting.getKey(), user(first.invitedUserId()).getEmailVerifiedAt());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void malformedAndUnknownTokensReturnGenericUnavailableResponse() throws Exception {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                null
        );
        String malformed = mockMvc.perform(acceptRequest("not-a-token")
                        .session(authenticatedSession(fixture.invitedUserId()))
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String unknown = mockMvc.perform(acceptRequest(tokenService.generate().rawToken())
                        .session(authenticatedSession(fixture.invitedUserId()))
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertEquals(objectMapper.readTree(malformed), objectMapper.readTree(unknown));
        assertEquals(OrganizationInvitationStatus.PENDING, invitationStatus(fixture));
        assertTrue(membership(fixture).isEmpty());
    }

    @Test
    void emailMismatchIsIndistinguishableFromUnavailableToken() throws Exception {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                null
        );

        String mismatch = mockMvc.perform(acceptRequest(fixture.rawToken())
                        .session(authenticatedSession(fixture.otherUserId()))
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String unknown = mockMvc.perform(acceptRequest(tokenService.generate().rawToken())
                        .session(authenticatedSession(fixture.invitedUserId()))
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertEquals(objectMapper.readTree(mismatch), objectMapper.readTree(unknown));
        assertEquals(OrganizationInvitationStatus.PENDING, invitationStatus(fixture));
        assertTrue(membership(fixture).isEmpty());
        assertUnverified(fixture.invitedUserId());
    }

    @Test
    void revokedAcceptedAndInactiveOrganizationInvitationsAreUnavailable() throws Exception {
        Fixture revoked = createFixture(
                OrganizationInvitationStatus.REVOKED,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                null
        );
        Fixture accepted = createFixture(
                OrganizationInvitationStatus.ACCEPTED,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                null
        );
        Fixture inactive = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.SUSPENDED,
                Instant.now().plusSeconds(3600),
                null
        );

        assertUnavailable(revoked);
        assertUnavailable(accepted);
        assertUnavailable(inactive);
        fixtures.forEach(created -> assertUnverified(created.invitedUserId()));
    }

    @Test
    void expiredPendingInvitationCommitsExpiredStatusBeforeReturningUnavailable()
            throws Exception {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().minusSeconds(10),
                null
        );

        mockMvc.perform(acceptRequest(fixture.rawToken())
                        .session(authenticatedSession(fixture.invitedUserId()))
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"));

        assertEquals(OrganizationInvitationStatus.EXPIRED, invitationStatus(fixture));
        assertTrue(membership(fixture).isEmpty());
        assertUnverified(fixture.invitedUserId());
    }

    @Test
    void existingActiveOrSuspendedMembershipIsNotReactivated() throws Exception {
        for (MembershipStatus existingStatus : List.of(
                MembershipStatus.ACTIVE,
                MembershipStatus.SUSPENDED
        )) {
            Fixture fixture = createFixture(
                    OrganizationInvitationStatus.PENDING,
                    OrganizationStatus.ACTIVE,
                    Instant.now().plusSeconds(3600),
                    existingStatus
            );

            mockMvc.perform(acceptRequest(fixture.rawToken())
                            .session(authenticatedSession(fixture.invitedUserId()))
                            .with(csrf()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail")
                            .value("User is already a member of this organization"));

            assertEquals(OrganizationInvitationStatus.PENDING, invitationStatus(fixture));
            assertEquals(existingStatus, membership(fixture).orElseThrow().getStatus());
        }
        fixtures.forEach(created -> assertUnverified(created.invitedUserId()));
    }

    @Test
    void membershipPersistenceFailureRollsBackInvitationAcceptance() {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                null
        );
        doThrow(new DataIntegrityViolationException("Simulated membership persistence failure"))
                .when(membershipRepository)
                .saveAndFlush(any(Membership.class));

        assertThrows(
                DataIntegrityViolationException.class,
                () -> asAuthenticated(
                        fixture.invitedUserId(),
                        () -> acceptanceService.accept(fixture.rawToken())
                )
        );

        assertEquals(OrganizationInvitationStatus.PENDING, invitationStatus(fixture));
        assertTrue(membership(fixture).isEmpty());
        assertUnverified(fixture.invitedUserId());
    }

    @Test
    void invitationAcceptanceFailureRollsBackMembershipCreation() {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                null
        );
        doAnswer(invocation -> {
            String tokenHash = invocation.getArgument(0);
            Optional<OrganizationInvitation> loaded = entityManager.createQuery("""
                            select invitation
                            from OrganizationInvitation invitation
                            where invitation.tokenHash = :tokenHash
                            """, OrganizationInvitation.class)
                    .setParameter("tokenHash", tokenHash)
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                    .getResultStream()
                    .findFirst();
            if (loaded.isEmpty()) {
                return loaded;
            }
            OrganizationInvitation invitationSpy = org.mockito.Mockito.spy(loaded.get());
            doThrow(new IllegalStateException("Simulated acceptance failure"))
                    .when(invitationSpy)
                    .accept(any(Instant.class));
            return Optional.of(invitationSpy);
        }).when(invitationRepository).findByTokenHashForUpdate(fixture.tokenHash());

        assertThrows(
                IllegalStateException.class,
                () -> asAuthenticated(
                        fixture.invitedUserId(),
                        () -> acceptanceService.accept(fixture.rawToken())
                )
        );

        assertEquals(OrganizationInvitationStatus.PENDING, invitationStatus(fixture));
        assertTrue(membership(fixture).isEmpty());
        assertUnverified(fixture.invitedUserId());
    }

    @Test
    void unauthenticatedRequestRequiresCsrfAndReturnsUnauthorizedWhenTokenIsPresent()
            throws Exception {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                null
        );

        mockMvc.perform(acceptRequest(fixture.rawToken()).with(csrf()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(acceptRequest(fixture.rawToken()))
                .andExpect(status().isForbidden());
    }

    @Test
    @Timeout(value = 150, unit = TimeUnit.SECONDS)
    void concurrentAcceptanceAttemptsCreateOnlyOneMembership() throws Exception {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                null
        );

        RaceResults results = runContending(
                fixture,
                () -> acceptAs(fixture.invitedUserId(), fixture.rawToken()),
                () -> acceptAs(fixture.invitedUserId(), fixture.rawToken())
        );

        assertTrue(List.of(results.first(), results.second()).contains("ACCEPTED"));
        assertTrue(List.of(results.first(), results.second()).contains("UNAVAILABLE"));
        assertEquals(OrganizationInvitationStatus.ACCEPTED, invitationStatus(fixture));
        assertEquals(MembershipStatus.ACTIVE, membership(fixture).orElseThrow().getStatus());
    }

    @Test
    @Timeout(value = 150, unit = TimeUnit.SECONDS)
    void acceptanceRacingDirectMemberAdditionUsesSharedEmailLock() throws Exception {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                null
        );

        RaceResults results = runContending(
                fixture,
                () -> acceptAs(fixture.invitedUserId(), fixture.rawToken()),
                () -> addMemberAs(fixture.ownerId(), fixture.organizationId(), fixture.email())
        );

        assertTrue(List.of(results.first(), results.second()).contains("ACCEPTED"));
        assertTrue(List.of(results.first(), results.second()).contains("CONFLICT"));
        assertEquals(OrganizationInvitationStatus.ACCEPTED, invitationStatus(fixture));
        assertEquals(1, membershipCount(fixture));
    }

    private RaceResults runContending(
            Fixture fixture,
            Callable<String> firstOperation,
            Callable<String> secondOperation
    ) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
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
                        .currentTransactionBackendPid(jdbcTemplate(), dataSource()));
                firstLockAcquired.countDown();
                if (!allowFirstToProceed.await(15, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Timed out releasing first advisory-lock holder");
                }
                return null;
            }
            // Arrival order is not lock order: request the lock only after the holder has it.
            if (!firstLockAcquired.await(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Holder did not acquire the advisory lock");
            }
            int backendPid = PostgreSqlAdvisoryLockTestSupport
                    .currentTransactionBackendPid(jdbcTemplate(), dataSource());
            waiterBackendPid.set(backendPid);
            secondBackendCaptured.countDown();
            invocation.callRealMethod();
            int backendPidAfterLock = PostgreSqlAdvisoryLockTestSupport
                    .currentTransactionBackendPid(jdbcTemplate(), dataSource());
            if (backendPid != backendPidAfterLock) {
                throw new IllegalStateException("Waiter backend PID changed during transaction");
            }
            return null;
        }).when(organizationEmailLockService).acquire(
                fixture.organizationId(),
                fixture.email()
        );

        try (PostgreSqlAdvisoryLockTestSupport.Race race =
                     new PostgreSqlAdvisoryLockTestSupport.Race(
                             ready,
                             start,
                             firstLockAcquired,
                             secondBackendCaptured,
                             allowFirstToProceed
                     )) {
            Future<String> first = race.submit(() -> awaitStartThenRun(
                    ready,
                    start,
                    firstOperation
            ));
            Future<String> second = race.submit(() -> awaitStartThenRun(
                    ready,
                    start,
                    secondOperation
            ));
            race.await(ready, 10, TimeUnit.SECONDS, "both acceptance workers to become ready");
            start.countDown();
            race.await(firstLockAcquired, 15, TimeUnit.SECONDS, "first worker to acquire advisory lock");
            race.await(secondBackendCaptured, 15, TimeUnit.SECONDS, "second worker to reach advisory lock");
            PostgreSqlAdvisoryLockTestSupport.awaitSameAdvisoryLockWait(
                    jdbcTemplate(),
                    holderBackendPid.get(),
                    waiterBackendPid.get(),
                    java.time.Duration.ofSeconds(15)
            );
            allowFirstToProceed.countDown();
            return new RaceResults(
                    first.get(30, TimeUnit.SECONDS),
                    second.get(30, TimeUnit.SECONDS)
            );
        }
    }

    private String acceptAs(UUID userId, String rawToken) {
        try {
            return asAuthenticated(
                    userId,
                    () -> acceptanceService.accept(rawToken).name()
            );
        } catch (RuntimeException exception) {
            if (exception instanceof com.teamos.common.exception.TenantResourceNotFoundException) {
                return "UNAVAILABLE";
            }
            throw exception;
        }
    }

    private String addMemberAs(UUID userId, UUID organizationId, String email) {
        try {
            return asAuthenticated(userId, () -> {
                membershipService.addMember(organizationId, email);
                return "ADDED";
            });
        } catch (MembershipConflictException exception) {
            return "CONFLICT";
        }
    }

    private static String awaitStartThenRun(
            CountDownLatch ready,
            CountDownLatch start,
            Callable<String> operation
    ) throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent acceptance start timed out");
        }
        return operation.call();
    }

    private <T> T asAuthenticated(UUID userId, Callable<T> operation) {
        TeamOsPrincipal principal = new TeamOsPrincipal(
                userId,
                "session-principal@example.com",
                null
        );
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        ));
        SecurityContextHolder.setContext(context);
        try {
            return operation.call();
        } catch (RuntimeException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private Fixture createFixture(
            OrganizationInvitationStatus status,
            OrganizationStatus organizationStatus,
            Instant expiresAt,
            MembershipStatus existingMembershipStatus
    ) {
        Instant persistedExpiresAt = expiresAt.truncatedTo(ChronoUnit.MICROS);
        Fixture fixture = inTransaction(() -> {
            String suffix = UUID.randomUUID().toString();
            User owner = User.createForRegistration(
                    "accept-owner-" + suffix + "@example.com",
                    "test-hash"
            );
            User invitedUser = User.createForRegistration(
                    "accept-user-" + suffix + "@example.com",
                    "test-hash"
            );
            User otherUser = User.createForRegistration(
                    "accept-other-" + suffix + "@example.com",
                    "test-hash"
            );
            Organization organization = Organization.createActive(
                    "Acceptance organization " + suffix,
                    "acceptance-" + suffix
            );
            if (organizationStatus != OrganizationStatus.ACTIVE) {
                ReflectionTestUtils.setField(organization, "status", organizationStatus);
            }

            entityManager.persist(owner);
            entityManager.persist(invitedUser);
            entityManager.persist(otherUser);
            entityManager.persist(organization);
            entityManager.persist(Membership.createOwner(owner, organization));
            if (existingMembershipStatus != null) {
                Membership existingMembership = Membership.createMember(invitedUser, organization);
                if (existingMembershipStatus != MembershipStatus.ACTIVE) {
                    ReflectionTestUtils.setField(
                            existingMembership,
                            "status",
                            existingMembershipStatus
                    );
                }
                entityManager.persist(existingMembership);
            }

            OrganizationInvitationTokenService.GeneratedToken generatedToken =
                    tokenService.generate();
            OrganizationInvitation invitation = OrganizationInvitation.create(
                    organization,
                    owner,
                    invitedUser.getEmail(),
                    generatedToken.tokenHash(),
                    persistedExpiresAt
            );
            if (status == OrganizationInvitationStatus.REVOKED) {
                invitation.revoke(Instant.now());
            } else if (status == OrganizationInvitationStatus.ACCEPTED) {
                invitation.accept(Instant.now());
            }
            entityManager.persist(invitation);
            entityManager.flush();

            return new Fixture(
                    organization.getId(),
                    owner.getId(),
                    invitedUser.getId(),
                    otherUser.getId(),
                    invitation.getId(),
                    invitedUser.getEmail(),
                    generatedToken.rawToken(),
                    generatedToken.tokenHash()
            );
        });
        fixtures.add(fixture);
        return fixture;
    }

    private void assertUnavailable(Fixture fixture) throws Exception {
        mockMvc.perform(acceptRequest(fixture.rawToken())
                        .session(authenticatedSession(fixture.invitedUserId()))
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"));
        assertTrue(membership(fixture).isEmpty());
    }

    private OrganizationInvitationStatus invitationStatus(Fixture fixture) {
        return inTransaction(() -> entityManager.find(
                OrganizationInvitation.class,
                fixture.invitationId()
        ).getStatus());
    }

    private Optional<Membership> membership(Fixture fixture) {
        return inTransaction(() -> entityManager.createQuery("""
                        select membership
                        from Membership membership
                        where membership.user.id = :userId
                          and membership.organization.id = :organizationId
                        """, Membership.class)
                .setParameter("userId", fixture.invitedUserId())
                .setParameter("organizationId", fixture.organizationId())
                .getResultStream()
                .findFirst());
    }

    private long membershipCount(Fixture fixture) {
        return inTransaction(() -> entityManager.createQuery("""
                        select count(membership)
                        from Membership membership
                        where membership.user.id = :userId
                          and membership.organization.id = :organizationId
                        """, Long.class)
                .setParameter("userId", fixture.invitedUserId())
                .setParameter("organizationId", fixture.organizationId())
                .getSingleResult());
    }

    private User user(UUID userId) {
        return inTransaction(() -> entityManager.find(User.class, userId));
    }

    private void assertUnverified(UUID userId) {
        User user = user(userId);
        assertNull(user.getEmailVerifiedAt());
        assertNull(user.getEmailVerificationSource());
    }

    /** Uses its own connection: statistics views are frozen inside an open transaction. */
    private void awaitBackendBlockedBy(int holderPid) throws SQLException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        try (Connection connection = dataSource().getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "select 1 from pg_stat_activity where ? = any(pg_blocking_pids(pid))")) {
            statement.setInt(1, holderPid);
            while (System.nanoTime() < deadline) {
                try (ResultSet blocked = statement.executeQuery()) {
                    if (blocked.next()) {
                        return;
                    }
                }
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
            }
        }
        throw new AssertionError("Second acceptance never waited on the first transaction");
    }

    private <T> T inTransaction(Callable<T> work) {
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
        TeamOsPrincipal principal = new TeamOsPrincipal(
                userId,
                "session-principal@example.com",
                null
        );
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        ));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                context
        );
        return session;
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder acceptRequest(
            String rawToken
    ) throws Exception {
        return post(ACCEPT_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new InvitationAcceptanceRequest(rawToken)));
    }

    private JdbcTemplate jdbcTemplate() {
        return applicationContext.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
    }

    private DataSource dataSource() {
        return applicationContext.getBean(DataSource.class);
    }

    private record Fixture(
            UUID organizationId,
            UUID ownerId,
            UUID invitedUserId,
            UUID otherUserId,
            UUID invitationId,
            String email,
            String rawToken,
            String tokenHash
    ) {
    }

    private record RaceResults(String first, String second) {
    }
}

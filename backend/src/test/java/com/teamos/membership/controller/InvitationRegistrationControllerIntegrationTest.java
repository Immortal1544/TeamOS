package com.teamos.membership.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.dto.InvitationRegistrationRequest;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.membership.entity.OrganizationInvitation;
import com.teamos.membership.entity.OrganizationInvitationStatus;
import com.teamos.membership.exception.MembershipConflictException;
import com.teamos.membership.repository.MembershipRepository;
import com.teamos.membership.repository.OrganizationInvitationRepository;
import com.teamos.membership.service.InvitationRegistrationService;
import com.teamos.membership.service.OrganizationEmailLockService;
import com.teamos.membership.service.OrganizationInvitationTokenService;
import com.teamos.membership.support.PostgreSqlAdvisoryLockTestSupport;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.user.entity.EmailVerificationSource;
import com.teamos.user.entity.User;
import com.teamos.user.repository.UserRepository;
import com.teamos.user.service.UserService;
import com.teamos.user.util.EmailNormalizer;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
class InvitationRegistrationControllerIntegrationTest {

    private static final String REGISTER_PATH = "/api/v1/invitations/register";
    private static final String PASSWORD = "correct horse battery staple";

    private final WebApplicationContext applicationContext;
    private final ObjectMapper objectMapper;
    private final EntityManager entityManager;
    private final PlatformTransactionManager transactionManager;
    private final InvitationRegistrationService registrationService;
    private final OrganizationInvitationTokenService tokenService;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbcTemplate;
    private final DataSource dataSource;
    private final List<Fixture> fixtures = new ArrayList<>();
    private final ThreadLocal<WorkerDiagnostic> currentWorkerDiagnostic = new ThreadLocal<>();

    @MockitoSpyBean
    private OrganizationEmailLockService organizationEmailLockService;

    @MockitoSpyBean
    private MembershipRepository membershipRepository;

    @MockitoSpyBean
    private OrganizationInvitationRepository invitationRepository;

    @MockitoSpyBean
    private UserService userService;

    private MockMvc mockMvc;

    @Autowired
    InvitationRegistrationControllerIntegrationTest(
            WebApplicationContext applicationContext,
            ObjectMapper objectMapper,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager,
            InvitationRegistrationService registrationService,
            OrganizationInvitationTokenService tokenService,
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JdbcTemplate jdbcTemplate,
            DataSource dataSource
    ) {
        this.applicationContext = applicationContext;
        this.objectMapper = objectMapper;
        this.entityManager = entityManager;
        this.transactionManager = transactionManager;
        this.registrationService = registrationService;
        this.tokenService = tokenService;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jdbcTemplate = jdbcTemplate;
        this.dataSource = dataSource;
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(applicationContext)
                .apply(springSecurity())
                .build();
    }

    @AfterEach
    void cleanUp() {
        reset(organizationEmailLockService, membershipRepository, invitationRepository, userService);
        inTransaction(() -> {
            List<Fixture> currentFixtures = List.copyOf(fixtures);
            for (Fixture fixture : currentFixtures) {
                entityManager.createQuery("""
                                delete from Membership membership
                                where membership.organization.id = :organizationId
                                """)
                        .setParameter("organizationId", fixture.organizationId())
                        .executeUpdate();
            }
            for (Fixture fixture : currentFixtures) {
                entityManager.createQuery("""
                                delete from OrganizationInvitation invitation
                                where invitation.id = :invitationId
                                """)
                        .setParameter("invitationId", fixture.invitationId())
                        .executeUpdate();
            }
            for (Fixture fixture : currentFixtures) {
                entityManager.createQuery("""
                                delete from Organization organization
                                where organization.id = :organizationId
                                """)
                        .setParameter("organizationId", fixture.organizationId())
                        .executeUpdate();
            }
            if (!currentFixtures.isEmpty()) {
                entityManager.createQuery("""
                                delete from User user
                                where user.email in :emails
                                   or user.id in :userIds
                                """)
                        .setParameter("emails", currentFixtures.stream()
                                .map(Fixture::email)
                                .distinct()
                                .toList())
                        .setParameter("userIds", currentFixtures.stream()
                                .map(Fixture::ownerId)
                                .distinct()
                                .toList())
                        .executeUpdate();
            }
            return null;
        });
        fixtures.clear();
    }

    @Test
    void successfulRegistrationCreatesOnlyAnActiveMemberAndDoesNotAuthenticate() throws Exception {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                false
        );
        long organizationsBefore = organizationCount();

        MvcResult result = mockMvc.perform(registerRequest(
                        fixture.rawToken(),
                        "  " + fixture.email().toUpperCase() + "  ",
                        PASSWORD
                ).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(content().string(""))
                .andReturn();

        assertEquals("", result.getResponse().getContentAsString());
        assertFalse(result.getResponse().getContentAsString().contains(fixture.rawToken()));
        assertFalse(result.getResponse().getContentAsString().contains(PASSWORD));
        User user = userRepository.findByEmailIgnoreCase(fixture.email()).orElseThrow();
        assertEquals(fixture.email(), user.getEmail());
        assertEquals(EmailVerificationSource.INVITATION, user.getEmailVerificationSource());
        assertNotNull(user.getEmailVerifiedAt());
        assertTrue(passwordEncoder.matches(
                PASSWORD,
                userRepository.findCredentialsByEmail(fixture.email()).orElseThrow().getPasswordHash()
        ));
        assertEquals(1, membershipCountForEmail(fixture));
        Membership member = membershipForEmail(fixture).orElseThrow();
        assertEquals(fixture.organizationId(), member.getOrganization().getId());
        assertEquals(MembershipRole.MEMBER, member.getRole());
        assertEquals(MembershipStatus.ACTIVE, member.getStatus());
        assertEquals(OrganizationInvitationStatus.ACCEPTED, invitationStatus(fixture));
        assertEquals(organizationsBefore, organizationCount());

        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
        var meRequest = get("/api/v1/auth/me");
        if (session != null) {
            meRequest.session(session);
        }
        mockMvc.perform(meRequest).andExpect(status().isUnauthorized());
    }

    @Test
    void emailMismatchIsGenericUnavailableAndPersistsNothing() throws Exception {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                false
        );
        String mismatch = mockMvc.perform(registerRequest(
                        fixture.rawToken(),
                        "different@example.com",
                        PASSWORD
                ).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String unknown = mockMvc.perform(registerRequest(
                        tokenService.generate().rawToken(),
                        fixture.email(),
                        PASSWORD
                ).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertEquals(objectMapper.readTree(mismatch), objectMapper.readTree(unknown));
        assertFalse(userRepository.existsByEmailIgnoreCase(fixture.email()));
        assertEquals(0, membershipCountForEmail(fixture));
        assertEquals(OrganizationInvitationStatus.PENDING, invitationStatus(fixture));
    }

    @Test
    void existingEmailReturnsGenericConflictWithoutAcceptingInvitation() throws Exception {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                false
        );
        inTransaction(() -> {
            entityManager.persist(User.createForRegistration(fixture.email(), "existing-hash"));
            entityManager.flush();
            return null;
        });

        String body = mockMvc.perform(registerRequest(
                        fixture.rawToken(),
                        fixture.email(),
                        PASSWORD
                ).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail")
                        .value("Registration conflicts with an existing account or organization identifier"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertFalse(body.contains(fixture.rawToken()));
        assertFalse(body.contains(PASSWORD));
        assertEquals(OrganizationInvitationStatus.PENDING, invitationStatus(fixture));
        assertEquals(0, membershipCountForEmail(fixture));
        assertEquals(1, userCountForEmail(fixture.email()));
    }

    @Test
    void malformedUnknownRevokedAcceptedExpiredAndInactiveInvitationsAreUnavailable()
            throws Exception {
        Fixture pending = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                false
        );
        String malformed = mockMvc.perform(registerRequest(
                        "not-a-token",
                        pending.email(),
                        PASSWORD
                ).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String unknown = mockMvc.perform(registerRequest(
                        tokenService.generate().rawToken(),
                        pending.email(),
                        PASSWORD
                ).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertEquals(objectMapper.readTree(malformed), objectMapper.readTree(unknown));
        assertFalse(malformed.contains(pending.rawToken()));
        assertFalse(malformed.contains(PASSWORD));
        assertEquals(OrganizationInvitationStatus.PENDING, invitationStatus(pending));
        assertFalse(userRepository.existsByEmailIgnoreCase(pending.email()));

        Fixture revoked = createFixture(
                OrganizationInvitationStatus.REVOKED,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                false
        );
        Fixture accepted = createFixture(
                OrganizationInvitationStatus.ACCEPTED,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                false
        );
        Fixture inactive = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.SUSPENDED,
                Instant.now().plusSeconds(3600),
                false
        );
        assertUnavailableRegistration(revoked);
        assertUnavailableRegistration(accepted);
        assertUnavailableRegistration(inactive);
        assertEquals(OrganizationInvitationStatus.REVOKED, invitationStatus(revoked));
        assertEquals(OrganizationInvitationStatus.ACCEPTED, invitationStatus(accepted));
    }

    @Test
    void expiredInvitationCommitsExpiredStatusBeforeReturningGenericUnavailable()
            throws Exception {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().minusSeconds(10),
                false
        );

        mockMvc.perform(registerRequest(fixture.rawToken(), fixture.email(), PASSWORD).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"));

        assertEquals(OrganizationInvitationStatus.EXPIRED, invitationStatus(fixture));
        assertFalse(userRepository.existsByEmailIgnoreCase(fixture.email()));
        assertEquals(0, membershipCountForEmail(fixture));
    }

    @Test
    void invalidEmailPasswordMalformedJsonAndMissingCsrfAreRejectedSafely() throws Exception {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                false
        );

        mockMvc.perform(registerRequest(fixture.rawToken(), "not-an-email", PASSWORD).with(csrf()))
                .andExpect(status().isBadRequest());
        String longUtf8Password = "\uD83D\uDE00".repeat(19);
        String passwordError = mockMvc.perform(registerRequest(
                        fixture.rawToken(),
                        fixture.email(),
                        longUtf8Password
                ).with(csrf()))
                .andExpect(status().isBadRequest())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String malformedJson = mockMvc.perform(post(REGISTER_PATH)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{"))
                .andExpect(status().isBadRequest())
                .andReturn()
                .getResponse()
                .getContentAsString();
        mockMvc.perform(registerRequest(fixture.rawToken(), fixture.email(), PASSWORD))
                .andExpect(status().isForbidden());

        assertFalse(passwordError.contains(fixture.rawToken()));
        assertFalse(passwordError.contains(longUtf8Password));
        assertFalse(malformedJson.contains(fixture.rawToken()));
        assertFalse(userRepository.existsByEmailIgnoreCase(fixture.email()));
        assertEquals(OrganizationInvitationStatus.PENDING, invitationStatus(fixture));
    }

    @Test
    void userPersistenceFailureRollsBackAllRegistrationWrites() {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                false
        );
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException("Simulated failure after user flush");
        }).when(userService).createForRegistration(eq(fixture.email()), anyString());

        assertThrows(
                IllegalStateException.class,
                () -> registrationService.register(registrationRequest(fixture))
        );

        assertFalse(userRepository.existsByEmailIgnoreCase(fixture.email()));
        assertEquals(0, membershipCountForEmail(fixture));
        assertEquals(OrganizationInvitationStatus.PENDING, invitationStatus(fixture));
    }

    @Test
    void membershipPersistenceFailureRollsBackPersistedUser() {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                false
        );
        doThrow(new IllegalStateException("Simulated membership persistence failure"))
                .when(membershipRepository)
                .saveAndFlush(any(Membership.class));

        assertThrows(
                IllegalStateException.class,
                () -> registrationService.register(registrationRequest(fixture))
        );

        assertFalse(userRepository.existsByEmailIgnoreCase(fixture.email()));
        assertEquals(0, membershipCountForEmail(fixture));
        assertEquals(OrganizationInvitationStatus.PENDING, invitationStatus(fixture));
    }

    @Test
    void invitationAcceptanceFailureRollsBackPersistedUserAndMembership() {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                false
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
            doThrow(new IllegalStateException("Simulated invitation acceptance failure"))
                    .when(invitationSpy)
                    .accept(any(Instant.class));
            return Optional.of(invitationSpy);
        }).when(invitationRepository).findByTokenHashForUpdate(fixture.tokenHash());

        assertThrows(
                IllegalStateException.class,
                () -> registrationService.register(registrationRequest(fixture))
        );

        assertFalse(userRepository.existsByEmailIgnoreCase(fixture.email()));
        assertEquals(0, membershipCountForEmail(fixture));
        assertEquals(OrganizationInvitationStatus.PENDING, invitationStatus(fixture));
    }

    @Test
    void onlyNamedUserEmailConstraintMapsToRegistrationConflict() {
        Fixture duplicate = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                false
        );
        DataIntegrityViolationException namedEmailViolation = constraintViolation(
                "ux_users_email_lower"
        );
        doThrow(namedEmailViolation).when(userService)
                .createForRegistration(eq(duplicate.email()), anyString());

        assertThrows(
                MembershipConflictException.class,
                () -> registrationService.register(registrationRequest(duplicate))
        );
        assertEquals(OrganizationInvitationStatus.PENDING, invitationStatus(duplicate));
        assertEquals(0, membershipCountForEmail(duplicate));

        Fixture unrelated = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                false
        );
        DataIntegrityViolationException unrelatedViolation =
                constraintViolation("fk_users_unrelated");
        doThrow(unrelatedViolation).when(userService)
                .createForRegistration(eq(unrelated.email()), anyString());

        DataIntegrityViolationException propagated = assertThrows(
                DataIntegrityViolationException.class,
                () -> registrationService.register(registrationRequest(unrelated))
        );
        assertEquals(unrelatedViolation, propagated);
        assertEquals(OrganizationInvitationStatus.PENDING, invitationStatus(unrelated));
        assertEquals(0, membershipCountForEmail(unrelated));
    }

    @Test
    @Timeout(value = 150, unit = TimeUnit.SECONDS)
    void concurrentRegistrationAgainstSameInvitationCreatesOneMembership() throws Exception {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                false
        );
        RaceResults results = runContending(
                fixture,
                () -> registerOutcome(fixture),
                () -> registerOutcome(fixture)
        );

        assertTrue(List.of(results.first(), results.second()).contains("CREATED"));
        assertTrue(List.of(results.first(), results.second()).contains("UNAVAILABLE"));
        assertEquals(1, userCountForEmail(fixture.email()));
        assertEquals(1, membershipCountForEmail(fixture));
        assertEquals(OrganizationInvitationStatus.ACCEPTED, invitationStatus(fixture));
    }

    @Test
    @Timeout(value = 90, unit = TimeUnit.SECONDS)
    void concurrentSameEmailRegistrationsAcrossInvitationsCreateOneUser() throws Exception {
        String email = "shared-registration-" + UUID.randomUUID() + "@example.com";
        Fixture firstFixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                false,
                email
        );
        Fixture secondFixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600),
                false,
                email
        );
        IndexDiagnostic indexDiagnostic = inspectUserEmailIndex();
        assertUserEmailIndex(indexDiagnostic);

        WorkerDiagnostic firstWorker = new WorkerDiagnostic("first", firstFixture);
        WorkerDiagnostic secondWorker = new WorkerDiagnostic("second", secondFixture);
        CountDownLatch prechecks = new CountDownLatch(2);
        doAnswer(invocation -> {
            WorkerDiagnostic diagnostic = requireCurrentWorkerDiagnostic();
            try {
                boolean exists = (boolean) invocation.callRealMethod();
                diagnostic.recordEmailPrecheck(exists);
                prechecks.countDown();
                if (!prechecks.await(20, TimeUnit.SECONDS)) {
                    throw new IllegalStateException(
                            "Email uniqueness prechecks did not synchronize"
                    );
                }
                return exists;
            } catch (RuntimeException | Error exception) {
                diagnostic.recordException("existsByEmail", exception);
                throw exception;
            }
        }).when(userService).existsByEmail(email);
        doAnswer(invocation -> {
            WorkerDiagnostic diagnostic = requireCurrentWorkerDiagnostic();
            try {
                User user = (User) invocation.callRealMethod();
                diagnostic.recordUserCreationReturned(user);
                return user;
            } catch (RuntimeException | Error exception) {
                diagnostic.recordException("createForRegistration", exception);
                throw exception;
            }
        }).when(userService).createForRegistration(eq(email), anyString());

        RegistrationRaceResults results = runConcurrently(
                () -> registerWithDiagnostics(firstFixture, firstWorker),
                () -> registerWithDiagnostics(secondFixture, secondWorker),
                firstWorker,
                secondWorker
        );

        List<UserDiagnostic> users = usersForNormalizedEmail(email);
        List<InvitationStateDiagnostic> invitationStates = List.of(
                invitationState(firstWorker, firstFixture),
                invitationState(secondWorker, secondFixture)
        );
        String diagnosticReport = registrationRaceDiagnostic(
                indexDiagnostic,
                results,
                users,
                invitationStates
        );
        List<String> outcomes = List.of(
                results.first().outcome(),
                results.second().outcome()
        );
        List<OrganizationInvitationStatus> statuses = invitationStates.stream()
                .map(InvitationStateDiagnostic::invitationStatus)
                .toList();

        assertAll("Concurrent registration diagnostics:\n" + diagnosticReport,
                        () -> assertWorkerSucceeded("first", results.first(), diagnosticReport),
                        () -> assertWorkerSucceeded("second", results.second(), diagnosticReport),
                () -> assertTrue(outcomes.contains("CREATED")),
                () -> assertTrue(outcomes.contains("CONFLICT")),
                () -> assertEquals(1, userCountForEmail(email)),
                () -> assertEquals(1, users.size(), "Normalized-email user rows"),
                () -> assertEquals(
                        1,
                        invitationStates.stream()
                                .mapToInt(state -> state.memberships().size())
                                .sum(),
                        "Membership rows for both invitation organizations"
                ),
                () -> assertEquals(
                        1,
                        membershipCountForEmail(firstFixture)
                                + membershipCountForEmail(secondFixture)
                ),
                () -> assertEquals(1, statuses.stream()
                        .filter(status -> status == OrganizationInvitationStatus.ACCEPTED)
                        .count()),
                () -> assertEquals(1, statuses.stream()
                        .filter(status -> status == OrganizationInvitationStatus.PENDING)
                        .count())
        );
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
                        .currentTransactionBackendPid(jdbcTemplate, dataSource));
                firstLockAcquired.countDown();
                if (!allowFirstToProceed.await(15, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Timed out releasing advisory-lock holder");
                }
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
            if (backendPid != PostgreSqlAdvisoryLockTestSupport
                    .currentTransactionBackendPid(jdbcTemplate, dataSource)) {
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
            race.await(ready, 10, TimeUnit.SECONDS, "both registration workers to become ready");
            start.countDown();
            race.await(firstLockAcquired, 15, TimeUnit.SECONDS, "first worker to acquire advisory lock");
            race.await(secondBackendCaptured, 15, TimeUnit.SECONDS, "second worker to reach advisory lock");
            PostgreSqlAdvisoryLockTestSupport.awaitSameAdvisoryLockWait(
                    jdbcTemplate,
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

    private RegistrationRaceResults runConcurrently(
            Callable<WorkerDiagnostic> firstOperation,
            Callable<WorkerDiagnostic> secondOperation,
            WorkerDiagnostic firstWorker,
            WorkerDiagnostic secondWorker
    ) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<WorkerDiagnostic> first = executor.submit(() ->
                    awaitStartThenRun(ready, start, firstOperation));
            Future<WorkerDiagnostic> second = executor.submit(() ->
                    awaitStartThenRun(ready, start, secondOperation));
            if (!ready.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Both registration workers did not become ready");
            }
            start.countDown();
            WorkerDiagnostic firstResult = collectWorkerResult(first, firstWorker);
            WorkerDiagnostic secondResult = collectWorkerResult(second, secondWorker);
            return new RegistrationRaceResults(
                    firstResult,
                    secondResult,
                    firstWorker.failure(),
                    secondWorker.failure()
            );
        } finally {
            executor.shutdownNow();
            if (!executor.awaitTermination(15, TimeUnit.SECONDS)) {
                throw new AssertionError("Registration workers did not terminate");
            }
        }
    }

    private WorkerDiagnostic collectWorkerResult(
            Future<WorkerDiagnostic> future,
            WorkerDiagnostic diagnostic
    ) throws InterruptedException {
        try {
            return future.get(40, TimeUnit.SECONDS);
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause() == null ? exception : exception.getCause();
            if (diagnostic.failure() == null) {
                diagnostic.recordUnexpectedFailure(cause);
            }
            return diagnostic;
        } catch (TimeoutException exception) {
            future.cancel(true);
            if (diagnostic.failure() == null) {
                diagnostic.recordUnexpectedFailure(exception);
            }
            return diagnostic;
        }
    }

    private String registerOutcome(Fixture fixture) {
        try {
            return registrationService.register(registrationRequest(fixture)).name();
        } catch (TenantResourceNotFoundException exception) {
            return "UNAVAILABLE";
        } catch (MembershipConflictException exception) {
            return "CONFLICT";
        }
    }

    private WorkerDiagnostic registerWithDiagnostics(
            Fixture fixture,
            WorkerDiagnostic diagnostic
    ) {
        currentWorkerDiagnostic.set(diagnostic);
        try {
            String outcome = registrationService.register(registrationRequest(fixture)).name();
            diagnostic.recordOutcome(outcome);
        } catch (MembershipConflictException exception) {
            diagnostic.recordMembershipConflict(exception);
        } catch (RuntimeException | Error exception) {
            diagnostic.recordUnexpectedFailure(exception);
            throw exception;
        } finally {
            currentWorkerDiagnostic.remove();
        }
        return diagnostic;
    }

    private WorkerDiagnostic requireCurrentWorkerDiagnostic() {
        WorkerDiagnostic diagnostic = currentWorkerDiagnostic.get();
        if (diagnostic == null) {
            throw new IllegalStateException("Registration diagnostic context is missing");
        }
        return diagnostic;
    }

    private static <T> T awaitStartThenRun(
            CountDownLatch ready,
            CountDownLatch start,
            Callable<T> operation
    ) throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent registration start timed out");
        }
        return operation.call();
    }

    private IndexDiagnostic inspectUserEmailIndex() {
        DatabaseSchemaDiagnostic database = jdbcTemplate.queryForObject(
                "select current_database(), current_schema()",
                (resultSet, rowNumber) -> new DatabaseSchemaDiagnostic(
                        resultSet.getString(1),
                        resultSet.getString(2)
                )
        );
        List<EmailIndexDiagnostic> indexes = jdbcTemplate.query("""
                        select index_class.relname,
                               index_info.indisunique,
                               index_info.indisvalid,
                               index_info.indisready,
                               pg_get_indexdef(index_info.indexrelid) as index_definition
                        from pg_index index_info
                        join pg_class table_class
                          on table_class.oid = index_info.indrelid
                        join pg_class index_class
                          on index_class.oid = index_info.indexrelid
                        join pg_namespace table_schema
                          on table_schema.oid = table_class.relnamespace
                        where table_schema.nspname = current_schema()
                          and table_class.relname = 'users'
                          and index_class.relname = 'ux_users_email_lower'
                        """,
                (resultSet, rowNumber) -> new EmailIndexDiagnostic(
                        resultSet.getString("relname"),
                        resultSet.getBoolean("indisunique"),
                        resultSet.getBoolean("indisvalid"),
                        resultSet.getBoolean("indisready"),
                        resultSet.getString("index_definition")
                )
        );
        return new IndexDiagnostic(database, indexes);
    }

    private static void assertUserEmailIndex(IndexDiagnostic diagnostic) {
        assertEquals(
                1,
                diagnostic.indexes().size(),
                "Expected ux_users_email_lower in the test datasource: " + diagnostic
        );
        EmailIndexDiagnostic index = diagnostic.indexes().get(0);
        assertTrue(index.unique(), "Expected a unique email index: " + diagnostic);
        assertTrue(index.valid(), "Expected a valid email index: " + diagnostic);
        assertTrue(index.ready(), "Expected an index ready for writes: " + diagnostic);
        assertTrue(
                usesLowerEmailExpression(index.definition()),
                "Expected the index definition to use lower(email): " + diagnostic
        );
    }

    private static boolean usesLowerEmailExpression(String definition) {
        String normalized = definition.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
        return normalized.contains("lower((email)::text)")
                || normalized.contains("lower(email)");
    }

    private List<UserDiagnostic> usersForNormalizedEmail(String email) {
        String normalizedEmail = EmailNormalizer.normalize(email);
        return inTransaction(() -> entityManager.createQuery("""
                        select user.id, user.email, user.createdAt
                        from User user
                        where lower(user.email) = :email
                        order by user.createdAt, user.id
                        """, Object[].class)
                .setParameter("email", normalizedEmail)
                .getResultList()
                .stream()
                .map(row -> new UserDiagnostic(
                        (UUID) row[0],
                        (String) row[1],
                        (Instant) row[2]
                ))
                .toList());
    }

    private InvitationStateDiagnostic invitationState(
            WorkerDiagnostic worker,
            Fixture fixture
    ) {
        List<MembershipDiagnostic> memberships = inTransaction(() ->
                entityManager.createQuery("""
                                select membership.id,
                                       membership.user.id,
                                       membership.user.email,
                                       membership.role,
                                       membership.status
                                from Membership membership
                                where lower(membership.user.email) = :email
                                  and membership.organization.id = :organizationId
                                order by membership.id
                                """, Object[].class)
                        .setParameter("email", EmailNormalizer.normalize(fixture.email()))
                        .setParameter("organizationId", fixture.organizationId())
                        .getResultList()
                        .stream()
                        .map(row -> new MembershipDiagnostic(
                                (UUID) row[0],
                                (UUID) row[1],
                                (String) row[2],
                                (MembershipRole) row[3],
                                (MembershipStatus) row[4]
                        ))
                        .toList());
        return new InvitationStateDiagnostic(
                worker.requestId(),
                fixture.organizationId(),
                fixture.invitationId(),
                invitationStatus(fixture),
                memberships
        );
    }

    private static String registrationRaceDiagnostic(
            IndexDiagnostic index,
            RegistrationRaceResults results,
            List<UserDiagnostic> users,
            List<InvitationStateDiagnostic> invitationStates
    ) {
        return "database/index=" + index
                + "\nworkers=[" + results.first() + ", " + results.second() + "]"
                + "\nworkerFailures=[" + results.firstFailure() + ", "
                + results.secondFailure() + "]"
                + "\nusers=" + users
                + "\ninvitationsAndMemberships=" + invitationStates;
    }

    private static void assertWorkerSucceeded(
            String requestId,
            WorkerDiagnostic worker,
            String diagnosticReport
    ) {
        if (worker.failureException() != null) {
            throw new AssertionError(
                    requestId + " registration worker failed:\n" + diagnosticReport,
                    worker.failureException()
            );
        }
    }

    private static String exceptionCauseChain(Throwable exception) {
        StringBuilder chain = new StringBuilder();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = exception;
        while (current != null && seen.add(current)) {
            if (chain.length() > 0) {
                chain.append(" -> ");
            }
            chain.append(current.getClass().getName())
                    .append(": ")
                    .append(current.getMessage());
            if (current instanceof ConstraintViolationException violation) {
                chain.append(" [constraintName=")
                        .append(violation.getConstraintName())
                        .append(']');
            }
            if (current instanceof SQLException sqlException) {
                chain.append(" [SQLState=").append(sqlException.getSQLState()).append(']');
            }
            current = current.getCause();
        }
        return chain.toString();
    }

    private void assertUnavailableRegistration(Fixture fixture) throws Exception {
        mockMvc.perform(registerRequest(fixture.rawToken(), fixture.email(), PASSWORD).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"));
        assertFalse(userRepository.existsByEmailIgnoreCase(fixture.email()));
        assertEquals(0, membershipCountForEmail(fixture));
    }

    private Fixture createFixture(
            OrganizationInvitationStatus status,
            OrganizationStatus organizationStatus,
            Instant expiresAt,
            boolean persistInvitee
    ) {
        String email = "invite-registration-" + UUID.randomUUID() + "@example.com";
        return createFixture(status, organizationStatus, expiresAt, persistInvitee, email);
    }

    private Fixture createFixture(
            OrganizationInvitationStatus status,
            OrganizationStatus organizationStatus,
            Instant expiresAt,
            boolean persistInvitee,
            String email
    ) {
        Instant persistedExpiresAt = expiresAt.truncatedTo(ChronoUnit.MICROS);
        Fixture fixture = inTransaction(() -> {
            String suffix = UUID.randomUUID().toString();
            User owner = User.createForRegistration(
                    "registration-owner-" + suffix + "@example.com",
                    "test-hash"
            );
            User invitee = User.createForRegistration(email, "test-hash");
            Organization organization = Organization.createActive(
                    "Invitation registration organization " + suffix,
                    "invite-registration-" + suffix
            );
            if (organizationStatus != OrganizationStatus.ACTIVE) {
                ReflectionTestUtils.setField(organization, "status", organizationStatus);
            }

            entityManager.persist(owner);
            if (persistInvitee) {
                entityManager.persist(invitee);
            }
            entityManager.persist(organization);
            entityManager.persist(Membership.createOwner(owner, organization));

            OrganizationInvitationTokenService.GeneratedToken generatedToken =
                    tokenService.generate();
            OrganizationInvitation invitation = OrganizationInvitation.create(
                    organization,
                    owner,
                    email,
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
                    invitee.getId(),
                    invitation.getId(),
                    email,
                    generatedToken.rawToken(),
                    generatedToken.tokenHash()
            );
        });
        fixtures.add(fixture);
        return fixture;
    }

    private InvitationRegistrationRequest registrationRequest(Fixture fixture) {
        return new InvitationRegistrationRequest(fixture.rawToken(), fixture.email(), PASSWORD);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder registerRequest(
            String token,
            String email,
            String password
    ) throws Exception {
        return post(REGISTER_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        new InvitationRegistrationRequest(token, email, password)
                ));
    }

    private long organizationCount() {
        return inTransaction(() -> entityManager.createQuery(
                        "select count(organization) from Organization organization",
                        Long.class
                ).getSingleResult());
    }

    private long userCountForEmail(String email) {
        return inTransaction(() -> entityManager.createQuery("""
                        select count(user)
                        from User user
                        where user.email = :email
                        """, Long.class)
                .setParameter("email", email)
                .getSingleResult());
    }

    private long membershipCountForEmail(Fixture fixture) {
        return inTransaction(() -> entityManager.createQuery("""
                        select count(membership)
                        from Membership membership
                        where membership.user.email = :email
                          and membership.organization.id = :organizationId
                        """, Long.class)
                .setParameter("email", fixture.email())
                .setParameter("organizationId", fixture.organizationId())
                .getSingleResult());
    }

    private Optional<Membership> membershipForEmail(Fixture fixture) {
        return inTransaction(() -> entityManager.createQuery("""
                        select membership
                        from Membership membership
                        where membership.user.email = :email
                          and membership.organization.id = :organizationId
                        """, Membership.class)
                .setParameter("email", fixture.email())
                .setParameter("organizationId", fixture.organizationId())
                .getResultStream()
                .findFirst());
    }

    private OrganizationInvitationStatus invitationStatus(Fixture fixture) {
        return inTransaction(() -> entityManager.find(
                OrganizationInvitation.class,
                fixture.invitationId()
        ).getStatus());
    }

    private DataIntegrityViolationException constraintViolation(String constraintName) {
        return new DataIntegrityViolationException(
                "Simulated constraint violation",
                new ConstraintViolationException(
                        "Simulated constraint violation",
                        new SQLException("Simulated constraint violation"),
                        constraintName
                )
        );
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

    private record Fixture(
            UUID organizationId,
            UUID ownerId,
            UUID inviteeId,
            UUID invitationId,
            String email,
            String rawToken,
            String tokenHash
    ) {
    }

    private static final class WorkerDiagnostic {

        private final String requestId;
        private final UUID organizationId;
        private final UUID invitationId;
        private final String email;
        private final List<String> exceptionCauseChains = new ArrayList<>();
        private Boolean emailPrecheckResult;
        private boolean userCreationReturned;
        private UUID createdUserId;
        private String createdEmail;
        private boolean membershipConflict;
        private String outcome = "NOT_FINISHED";
        private String failure;
        private Throwable failureException;

        private WorkerDiagnostic(String requestId, Fixture fixture) {
            this.requestId = requestId;
            this.organizationId = fixture.organizationId();
            this.invitationId = fixture.invitationId();
            this.email = fixture.email();
        }

        private void recordEmailPrecheck(boolean exists) {
            emailPrecheckResult = exists;
        }

        private void recordUserCreationReturned(User user) {
            userCreationReturned = true;
            createdUserId = user.getId();
            createdEmail = user.getEmail();
        }

        private void recordMembershipConflict(MembershipConflictException exception) {
            membershipConflict = true;
            outcome = "CONFLICT";
            recordException("MembershipConflictException", exception);
        }

        private void recordOutcome(String result) {
            outcome = result;
        }

        private void recordException(String stage, Throwable exception) {
            exceptionCauseChains.add(stage + ": " + exceptionCauseChain(exception));
        }

        private void recordUnexpectedFailure(Throwable exception) {
            outcome = "FAILED";
            failure = exceptionCauseChain(exception);
            failureException = exception;
            recordException("unexpected worker failure", exception);
        }

        private String requestId() {
            return requestId;
        }

        private String outcome() {
            return outcome;
        }

        private String failure() {
            return failure;
        }

        private Throwable failureException() {
            return failureException;
        }

        @Override
        public String toString() {
            return "WorkerDiagnostic{"
                    + "requestId='" + requestId + '\''
                    + ", organizationId=" + organizationId
                    + ", invitationId=" + invitationId
                    + ", email='" + email + '\''
                    + ", emailPrecheckResult=" + emailPrecheckResult
                    + ", userCreationReturned=" + userCreationReturned
                    + ", createdUserId=" + createdUserId
                    + ", createdEmail='" + createdEmail + '\''
                    + ", membershipConflict=" + membershipConflict
                    + ", outcome='" + outcome + '\''
                    + ", failure='" + failure + '\''
                    + ", exceptionCauseChains=" + exceptionCauseChains
                    + '}';
        }
    }

    private record DatabaseSchemaDiagnostic(String database, String schema) {
    }

    private record EmailIndexDiagnostic(
            String name,
            boolean unique,
            boolean valid,
            boolean ready,
            String definition
    ) {
    }

    private record IndexDiagnostic(
            DatabaseSchemaDiagnostic database,
            List<EmailIndexDiagnostic> indexes
    ) {
    }

    private record RegistrationRaceResults(
            WorkerDiagnostic first,
            WorkerDiagnostic second,
            String firstFailure,
            String secondFailure
    ) {
    }

    private record UserDiagnostic(UUID id, String email, Instant createdAt) {
    }

    private record MembershipDiagnostic(
            UUID id,
            UUID userId,
            String email,
            MembershipRole role,
            MembershipStatus status
    ) {
    }

    private record InvitationStateDiagnostic(
            String requestId,
            UUID organizationId,
            UUID invitationId,
            OrganizationInvitationStatus invitationStatus,
            List<MembershipDiagnostic> memberships
    ) {
    }

    private record RaceResults(String first, String second) {
    }
}

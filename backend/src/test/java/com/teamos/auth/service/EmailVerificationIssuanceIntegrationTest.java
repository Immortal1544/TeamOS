package com.teamos.auth.service;

import com.teamos.auth.crypto.EmailVerificationTokenEncryptionService;
import com.teamos.auth.dto.RegistrationRequest;
import com.teamos.auth.dto.RegistrationResponse;
import com.teamos.auth.entity.EmailVerification;
import com.teamos.auth.entity.EmailVerificationIssueReason;
import com.teamos.auth.entity.EmailVerificationStatus;
import com.teamos.auth.repository.EmailVerificationRepository;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.dto.InvitationRegistrationRequest;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.OrganizationInvitation;
import com.teamos.membership.service.InvitationRegistrationService;
import com.teamos.membership.service.OrganizationInvitationAcceptanceService;
import com.teamos.membership.service.OrganizationInvitationTokenService;
import com.teamos.organization.entity.Organization;
import com.teamos.security.TeamOsPrincipal;
import com.teamos.user.entity.User;
import com.teamos.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@TestPropertySource(properties = {
        "teamos.email-verification.enabled=true",
        "teamos.invitations.encryption.active-key-id=test-key-v1",
        "teamos.invitations.encryption.active-key-base64=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
class EmailVerificationIssuanceIntegrationTest {

    private static final String PASSWORD = "correct horse battery staple";

    @Autowired
    private EmailVerificationIssuanceService issuanceService;
    @Autowired
    private EmailVerificationRepository verificationRepository;
    @Autowired
    private EmailVerificationTokenService tokenService;
    @Autowired
    private EmailVerificationTokenEncryptionService encryptionService;
    @Autowired
    private AccountRegistrationService registrationService;
    @Autowired
    private InvitationRegistrationService invitationRegistrationService;
    @Autowired
    private OrganizationInvitationAcceptanceService acceptanceService;
    @Autowired
    private OrganizationInvitationTokenService invitationTokenService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private DataSource dataSource;

    @AfterEach
    void removeFailureTriggers() {
        jdbcTemplate.execute("DROP TRIGGER IF EXISTS fail_verification ON email_verifications");
        jdbcTemplate.execute("DROP FUNCTION IF EXISTS fail_verification()");
    }

    @Test
    void publicRegistrationQueuesOneEncryptedTokenLastingTwentyFourHours() {
        RegistrationResponse response = register("queued");

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT * FROM email_verifications WHERE user_id = ?", response.user().id());
        assertEquals("QUEUED", row.get("status"));
        assertEquals("REGISTRATION", row.get("issue_reason"));
        assertNull(row.get("invalidated_at"));

        EmailVerification verification = verificationRepository
                .findById((UUID) row.get("id")).orElseThrow();
        Duration lifetime = Duration.between(
                verification.getIssuedAt(), verification.getExpiresAt());
        assertTrue(lifetime.compareTo(Duration.ofHours(24)) <= 0, lifetime.toString());
        assertTrue(lifetime.compareTo(Duration.ofHours(24).minusSeconds(5)) > 0, lifetime.toString());
        assertFalse(verification.getNextAttemptAt().isAfter(verification.getIssuedAt()));

        String rawToken = encryptionService.decrypt(
                verification.getId(),
                response.user().id(),
                verification.getEncryptionKeyId(),
                verification.getEncryptionNonce(),
                verification.getTokenCiphertext()
        );
        assertEquals(tokenService.hash(rawToken), verification.getTokenHash());
        assertFalse(response.toString().contains(rawToken));
        assertNull(userRepository.findById(response.user().id()).orElseThrow().getEmailVerifiedAt());
    }

    @Test
    void invitationRegistrationStillVerifiesTheUserAndIssuesNoToken() {
        Invitation invitation = createInvitation(
                "invited-" + UUID.randomUUID() + "@example.com");

        invitationRegistrationService.register(new InvitationRegistrationRequest(
                invitation.rawToken(), invitation.email(), PASSWORD));

        User user = userRepository.findByEmailIgnoreCase(invitation.email()).orElseThrow();
        assertNotNull(user.getEmailVerifiedAt());
        assertEquals(0, rows(user.getId()));
    }

    @Test
    void issuanceRequiresTheCallersTransaction() {
        User user = createUser();

        assertThrows(IllegalTransactionStateException.class,
                () -> issuanceService.issue(user, EmailVerificationIssueReason.REGISTRATION));
        assertEquals(0, rows(user.getId()));
    }

    @Test
    void issuedTokenRollsBackWithTheCallersTransaction() {
        User user = createUser();

        assertThrows(IllegalStateException.class, () -> inTransaction(() -> {
            issuanceService.issue(user, EmailVerificationIssueReason.REGISTRATION);
            assertEquals(1, rows(user.getId()));
            throw new IllegalStateException("simulated caller failure");
        }));

        assertEquals(0, rows(user.getId()));
    }

    @Test
    void verifiedUserReceivesNoToken() {
        User user = createUser();
        jdbcTemplate.update("""
                UPDATE users
                SET email_verified_at = clock_timestamp(), email_verification_source = 'LINK'
                WHERE id = ?
                """, user.getId());

        assertEquals(Optional.empty(), issue(user));
        assertEquals(0, rows(user.getId()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"QUEUED", "PROCESSING", "RETRY", "SENT", "FAILED"})
    void reissueInvalidatesTheLiveRowInEveryStatusWithinTheSchemaConstraints(String status) {
        User user = createUser();
        UUID previous = insertRow(user.getId(), status);

        UUID replacement = issue(user).orElseThrow();

        Map<String, Object> closed = row(previous);
        boolean delivered = status.equals("SENT") || status.equals("FAILED");
        assertEquals(delivered ? status : "CANCELLED", closed.get("status"));
        assertNotNull(closed.get("invalidated_at"));
        assertNull(closed.get("consumed_at"));
        assertNull(closed.get("token_ciphertext"));
        assertNull(closed.get("encryption_nonce"));
        assertNull(closed.get("encryption_key_id"));
        assertNull(closed.get("lease_expires_at"));
        assertEquals(status.equals("SENT"), closed.get("provider_message_id") != null);
        assertEquals(closed.get("invalidated_at"), closed.get("updated_at"));

        EmailVerification live = inTransaction(
                () -> verificationRepository.findLiveByUserId(user.getId()).orElseThrow());
        assertEquals(replacement, live.getId());
        assertEquals(EmailVerificationStatus.QUEUED, live.getStatus());
    }

    @Test
    void invalidationLeavesClosedRowsAndOtherUsersUntouched() {
        User user = createUser();
        UUID consumed = insertRow(user.getId(), "SENT");
        jdbcTemplate.update(
                "UPDATE email_verifications SET consumed_at = clock_timestamp() WHERE id = ?",
                consumed);
        UUID othersRow = insertRow(createUser().getId(), "QUEUED");
        Map<String, Object> consumedBefore = row(consumed);
        Map<String, Object> othersBefore = row(othersRow);

        int closed = inTransaction(() -> verificationRepository.invalidateLiveByUserId(
                user.getId(), Instant.now()));

        assertEquals(0, closed);
        assertEquals(consumedBefore.get("updated_at"), row(consumed).get("updated_at"));
        assertNull(row(consumed).get("invalidated_at"));
        assertEquals(othersBefore.get("updated_at"), row(othersRow).get("updated_at"));
        assertNull(row(othersRow).get("invalidated_at"));
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void concurrentIssuersForOneUserLeaveExactlyOneLiveRow() throws Exception {
        User user = createUser();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Optional<UUID>> second = inTransaction(() -> {
                int holderPid = currentBackendPid();
                issuanceService.issue(user, EmailVerificationIssueReason.REGISTRATION);
                Future<Optional<UUID>> waiting = executor.submit(() -> issue(user));
                awaitStatementBlockedBy(holderPid, "for no key update");
                return waiting;
            });

            UUID latest = second.get(30, TimeUnit.SECONDS).orElseThrow();
            assertEquals(2, rows(user.getId()));
            assertEquals(1, liveRows(user.getId()));
            assertNull(row(latest).get("invalidated_at"));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void acceptanceBehindAnUncommittedIssuanceInvalidatesTheNewToken() throws Exception {
        User user = createUser();
        Invitation invitation = createInvitation(user.getEmail());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Map.Entry<UUID, Future<?>> state = inTransaction(() -> {
                int holderPid = currentBackendPid();
                UUID issued = issuanceService
                        .issue(user, EmailVerificationIssueReason.REGISTRATION).orElseThrow();
                Future<?> acceptance = executor.submit(() -> acceptAs(user, invitation));
                // Reaching the user update shows that the membership insert, with its
                // key-share lock on the user row, was not blocked by the issuance lock.
                awaitStatementBlockedBy(holderPid, "update users");
                return Map.entry(issued, acceptance);
            });

            state.getValue().get(30, TimeUnit.SECONDS);
            Map<String, Object> closed = row(state.getKey());
            assertEquals("CANCELLED", closed.get("status"));
            assertNotNull(closed.get("invalidated_at"));
            assertNull(closed.get("token_ciphertext"));
            assertEquals(0, liveRows(user.getId()));
            assertEquals(1, memberships(user.getId()));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void issuanceBehindAnUncommittedAcceptanceIssuesNothing() throws Exception {
        User user = createUser();
        UUID earlier = issue(user).orElseThrow();
        Invitation invitation = createInvitation(user.getEmail());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Optional<UUID>> issuance = inTransaction(() -> {
                int holderPid = currentBackendPid();
                acceptAs(user, invitation);
                Future<Optional<UUID>> waiting = executor.submit(() -> issue(user));
                awaitStatementBlockedBy(holderPid, "for no key update");
                return waiting;
            });

            assertEquals(Optional.empty(), issuance.get(30, TimeUnit.SECONDS));
            assertEquals(1, rows(user.getId()));
            assertNotNull(row(earlier).get("invalidated_at"));
            assertEquals(0, liveRows(user.getId()));
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * The trigger fires after the invalidation update, and raises its message only when the
     * earlier acceptance writes are already visible, so the rollback has something to undo.
     */
    @Test
    void invalidationFailureRollsBackTheWholeInvitationAcceptance() {
        User user = createUser();
        UUID verificationId = issue(user).orElseThrow();
        Invitation invitation = createInvitation(user.getEmail());
        Map<String, Object> verificationBefore = row(verificationId);
        Map<String, Object> invitationBefore = invitationRow(invitation);
        jdbcTemplate.execute("""
                CREATE FUNCTION fail_verification() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF EXISTS (
                        SELECT 1
                        FROM users u
                        JOIN memberships m ON m.user_id = u.id
                        JOIN organization_invitations i ON i.email_normalized = u.email
                        WHERE u.id = NEW.user_id
                          AND u.email_verified_at IS NOT NULL
                          AND i.status = 'ACCEPTED'
                    ) THEN
                        RAISE EXCEPTION 'simulated invalidation failure';
                    END IF;
                    RAISE EXCEPTION 'acceptance writes were not visible to the trigger';
                END
                $$
                """);
        jdbcTemplate.execute("CREATE TRIGGER fail_verification "
                + "AFTER UPDATE ON email_verifications "
                + "FOR EACH ROW EXECUTE FUNCTION fail_verification()");

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> acceptAs(user, invitation));

        assertTrue(causedBy(failure, "simulated invalidation failure"));
        assertEquals(0, memberships(user.getId()));
        Map<String, Object> invitationAfter = invitationRow(invitation);
        assertEquals("PENDING", invitationAfter.get("status"));
        assertNull(invitationAfter.get("accepted_at"));
        assertEquals(invitationBefore, invitationAfter);
        assertEquals(1, count("""
                SELECT count(*) FROM users
                WHERE id = ? AND email_verified_at IS NULL AND email_verification_source IS NULL
                """, user.getId()));
        Map<String, Object> verificationAfter = row(verificationId);
        assertEquals(verificationBefore.keySet(), verificationAfter.keySet());
        verificationBefore.forEach((column, value) -> assertTrue(
                Objects.deepEquals(value, verificationAfter.get(column)),
                "Column changed: " + column));
        assertEquals(1, rows(user.getId()));
    }

    /** The immediate trigger fails the insert itself; the deferred one fails the commit. */
    @ParameterizedTest
    @ValueSource(strings = {"IMMEDIATE", "DEFERRED"})
    void verificationPersistenceFailureRollsBackTheWholeRegistration(String timing) {
        jdbcTemplate.execute("""
                CREATE FUNCTION fail_verification() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'simulated verification persistence failure';
                END
                $$
                """);
        jdbcTemplate.execute("CREATE CONSTRAINT TRIGGER fail_verification "
                + "AFTER INSERT ON email_verifications DEFERRABLE INITIALLY " + timing
                + " FOR EACH ROW EXECUTE FUNCTION fail_verification()");
        String suffix = UUID.randomUUID().toString().substring(0, 12);
        String email = "atomic-" + suffix + "@example.com";
        int membershipsBefore = count("SELECT count(*) FROM memberships");
        int verificationsBefore = count("SELECT count(*) FROM email_verifications");

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> registrationService.register(new RegistrationRequest(
                        email, PASSWORD, "Atomic Team", "atomic-" + suffix)));

        assertTrue(causedBy(failure, "simulated verification persistence failure"));
        assertEquals(0, count("SELECT count(*) FROM users WHERE email = ?", email));
        assertEquals(0, count(
                "SELECT count(*) FROM organizations WHERE slug = ?", "atomic-" + suffix));
        assertEquals(membershipsBefore, count("SELECT count(*) FROM memberships"));
        assertEquals(verificationsBefore, count("SELECT count(*) FROM email_verifications"));
    }

    private static boolean causedBy(Throwable failure, String message) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause.getMessage() != null && cause.getMessage().contains(message)) {
                return true;
            }
        }
        return false;
    }

    private RegistrationResponse register(String prefix) {
        String suffix = UUID.randomUUID().toString().substring(0, 12);
        return registrationService.register(new RegistrationRequest(
                prefix + "-" + suffix + "@example.com",
                PASSWORD,
                "Verification Team",
                prefix + "-" + suffix
        ));
    }

    private User createUser() {
        return userRepository.saveAndFlush(User.createForRegistration(
                "issuance-" + UUID.randomUUID() + "@example.com", "test-hash"));
    }

    private Optional<UUID> issue(User user) {
        return inTransaction(
                () -> issuanceService.issue(user, EmailVerificationIssueReason.RESEND));
    }

    private Invitation createInvitation(String email) {
        return inTransaction(() -> {
            String suffix = UUID.randomUUID().toString();
            User owner = User.createForRegistration(
                    "owner-" + suffix + "@example.com", "test-hash");
            Organization organization = Organization.createActive(
                    "Issuance " + suffix, "issuance-" + suffix);
            entityManager.persist(owner);
            entityManager.persist(organization);
            entityManager.persist(Membership.createOwner(owner, organization));
            OrganizationInvitationTokenService.GeneratedToken token =
                    invitationTokenService.generate();
            entityManager.persist(OrganizationInvitation.create(
                    organization,
                    owner,
                    email,
                    token.tokenHash(),
                    Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.MICROS)
            ));
            return new Invitation(token.rawToken(), email);
        });
    }

    private Object acceptAs(User user, Invitation invitation) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        TeamOsPrincipal principal = new TeamOsPrincipal(user.getId(), user.getEmail(), null);
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities()));
        SecurityContextHolder.setContext(context);
        try {
            return acceptanceService.accept(invitation.rawToken());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private UUID insertRow(UUID userId, String status) {
        UUID id = UUID.randomUUID();
        boolean pending = !status.equals("SENT") && !status.equals("FAILED");
        jdbcTemplate.update("""
                        INSERT INTO email_verifications (
                            id, user_id, issue_reason, token_hash, expires_at, status,
                            next_attempt_at, lease_expires_at, provider_message_id,
                            token_ciphertext, encryption_nonce, encryption_key_id)
                        VALUES (?, ?, 'REGISTRATION', ?, clock_timestamp() + interval '1 day', ?,
                            clock_timestamp(),
                            CASE WHEN ? THEN clock_timestamp() + interval '1 minute' END,
                            ?,
                            CASE WHEN ? THEN decode(repeat('00', 16), 'hex') END,
                            CASE WHEN ? THEN decode(repeat('00', 12), 'hex') END,
                            CASE WHEN ? THEN 'test-key-v1' END)
                        """,
                id,
                userId,
                tokenService.generate().tokenHash(),
                status,
                status.equals("PROCESSING"),
                status.equals("SENT") ? "provider-message" : null,
                pending,
                pending,
                pending
        );
        return id;
    }

    private Map<String, Object> invitationRow(Invitation invitation) {
        return jdbcTemplate.queryForMap(
                "SELECT * FROM organization_invitations WHERE token_hash = ?",
                invitationTokenService.hash(invitation.rawToken()));
    }

    private Map<String, Object> row(UUID id) {
        return jdbcTemplate.queryForMap("SELECT * FROM email_verifications WHERE id = ?", id);
    }

    private int rows(UUID userId) {
        return count("SELECT count(*) FROM email_verifications WHERE user_id = ?", userId);
    }


    private int liveRows(UUID userId) {
        return count("""
                SELECT count(*) FROM email_verifications
                WHERE user_id = ? AND consumed_at IS NULL AND invalidated_at IS NULL
                """, userId);
    }

    private int memberships(UUID userId) {
        return count("SELECT count(*) FROM memberships WHERE user_id = ?", userId);
    }

    private int count(String sql, Object... arguments) {
        return jdbcTemplate.queryForObject(sql, Integer.class, arguments);
    }

    private int currentBackendPid() {
        return jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class);
    }

    /** Uses its own connection: statistics views are frozen inside an open transaction. */
    private void awaitStatementBlockedBy(int holderPid, String statementFragment) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT 1 FROM pg_stat_activity
                     WHERE ? = ANY(pg_blocking_pids(pid)) AND position(? IN lower(query)) > 0
                     """)) {
            statement.setInt(1, holderPid);
            statement.setString(2, statementFragment);
            while (System.nanoTime() < deadline) {
                try (ResultSet blocked = statement.executeQuery()) {
                    if (blocked.next()) {
                        return;
                    }
                }
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
        throw new AssertionError("No '" + statementFragment + "' statement waited on the holder");
    }

    private <T> T inTransaction(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }

    private record Invitation(String rawToken, String email) {
    }
}

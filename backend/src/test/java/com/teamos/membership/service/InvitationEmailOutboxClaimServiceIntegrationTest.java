package com.teamos.membership.service;

import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.crypto.InvitationEncryptionContext;
import com.teamos.membership.crypto.InvitationEncryptionProperties;
import com.teamos.membership.crypto.InvitationTokenEncryptionService;
import com.teamos.membership.entity.InvitationEmailOutbox;
import com.teamos.membership.entity.InvitationEmailOutboxStatus;
import com.teamos.membership.entity.OrganizationInvitation;
import com.teamos.membership.entity.OrganizationInvitationStatus;
import com.teamos.membership.email.InvitationEmailDeliveryData;
import com.teamos.membership.email.InvitationEmailDeliveryDataService;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
class InvitationEmailOutboxClaimServiceIntegrationTest {

    private static final Duration TEST_LEASE = Duration.ofMinutes(2);
    private final InvitationEmailOutboxClaimService claimService;
    private final InvitationEmailDeliveryDataService deliveryDataService;
    private final EntityManager entityManager;
    private final PlatformTransactionManager transactionManager;
    private final List<Fixture> fixtures = new ArrayList<>();

    @Autowired
    InvitationEmailOutboxClaimServiceIntegrationTest(
            InvitationEmailOutboxClaimService claimService,
            InvitationEmailDeliveryDataService deliveryDataService,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager
    ) {
        this.claimService = claimService;
        this.deliveryDataService = deliveryDataService;
        this.entityManager = entityManager;
        this.transactionManager = transactionManager;
    }

    @AfterEach
    void removeFixtures() {
        inTransaction(() -> {
            for (Fixture fixture : List.copyOf(fixtures)) {
                entityManager.createNativeQuery("DELETE FROM invitation_email_outbox WHERE id = :id")
                        .setParameter("id", fixture.outboxId())
                        .executeUpdate();
                entityManager.createNativeQuery("DELETE FROM organization_invitations WHERE id = :id")
                        .setParameter("id", fixture.invitationId())
                        .executeUpdate();
                entityManager.createNativeQuery("DELETE FROM organizations WHERE id = :id")
                        .setParameter("id", fixture.organizationId())
                        .executeUpdate();
                entityManager.createNativeQuery("DELETE FROM users WHERE id = :id")
                        .setParameter("id", fixture.userId())
                        .executeUpdate();
            }
            return null;
        });
        fixtures.clear();
    }

    @Test
    void claimsSingleDueRecordAndIncrementsClaimAttempt() {
        Fixture fixture = createFixture();

        List<ClaimedInvitationEmailOutbox> claims = claimService.claimEligible(1, TEST_LEASE);

        assertEquals(1, claims.size());
        assertEquals(fixture.outboxId(), claims.getFirst().outboxId());
        assertEquals(fixture.invitationId(), claims.getFirst().invitationId());
        assertEquals(1, claims.getFirst().attemptNumber());
        OutboxState state = readState(fixture.outboxId());
        assertEquals(InvitationEmailOutboxStatus.PROCESSING, state.status());
        assertEquals(1, state.attemptCount());
        assertTrue(state.leaseExpiresAt().isAfter(Instant.now()));
    }

    @Test
    void claimBatchHonorsLimitAndOnlyClaimsDueQueuedOrRetryRecords() {
        Fixture queued = createFixture();
        Fixture retry = createFixture();
        Fixture additionalQueued = createFixture();
        Fixture futureRetry = createFixture();
        Fixture processing = createFixture();
        Fixture sent = createFixture();
        Fixture failed = createFixture();
        setState(retry, "RETRY", 2, "CURRENT_TIMESTAMP - INTERVAL '1 minute'",
                "NULL", "NULL");
        setState(futureRetry, "RETRY", 3, "CURRENT_TIMESTAMP + INTERVAL '10 minutes'",
                "NULL", "NULL");
        setState(processing, "PROCESSING", 4, "CURRENT_TIMESTAMP - INTERVAL '1 minute'",
                "CURRENT_TIMESTAMP + INTERVAL '10 minutes'", "NULL");
        setState(sent, "SENT", 2, "CURRENT_TIMESTAMP - INTERVAL '1 minute'",
                "NULL", "'provider-message-id'");
        setState(failed, "FAILED", 5, "CURRENT_TIMESTAMP - INTERVAL '1 minute'",
                "NULL", "NULL");

        List<ClaimedInvitationEmailOutbox> claims = claimService.claimEligible(2, TEST_LEASE);

        assertEquals(2, claims.size());
        assertTrue(claims.stream().anyMatch(claim -> claim.outboxId().equals(queued.outboxId())));
        assertTrue(claims.stream().anyMatch(claim -> claim.outboxId().equals(retry.outboxId())));
        assertEquals(InvitationEmailOutboxStatus.QUEUED, readState(additionalQueued.outboxId()).status());
        assertEquals(InvitationEmailOutboxStatus.RETRY, readState(futureRetry.outboxId()).status());
        assertEquals(InvitationEmailOutboxStatus.PROCESSING, readState(processing.outboxId()).status());
        assertEquals(InvitationEmailOutboxStatus.SENT, readState(sent.outboxId()).status());
        assertEquals(InvitationEmailOutboxStatus.FAILED, readState(failed.outboxId()).status());
    }

    @Test
    void concurrentClaimersSkipLockedRowsAndNeverClaimTheSameRecord() throws Exception {
        Fixture first = createFixture();
        Fixture second = createFixture();
        CountDownLatch holderClaimed = new CountDownLatch(1);
        CountDownLatch releaseHolder = new CountDownLatch(1);
        AtomicReference<ClaimedInvitationEmailOutbox> heldClaim = new AtomicReference<>();
        ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "outbox-claim-test-worker");
            thread.setDaemon(true);
            return thread;
        });
        Future<?> holder = null;
        try {
            holder = executor.submit(() -> inTransaction(() -> {
                ClaimedInvitationEmailOutbox claim = claimService.claimEligible(1, TEST_LEASE)
                        .getFirst();
                heldClaim.set(claim);
                holderClaimed.countDown();
                await(releaseHolder);
                return null;
            }));
            assertTrue(holderClaimed.await(5, TimeUnit.SECONDS), "First claimer did not claim a row");

            List<ClaimedInvitationEmailOutbox> secondClaims =
                    claimService.claimEligible(1, TEST_LEASE);

            assertEquals(1, secondClaims.size());
            assertNotEquals(heldClaim.get().outboxId(), secondClaims.getFirst().outboxId());
            assertTrue(List.of(first.outboxId(), second.outboxId()).contains(heldClaim.get().outboxId()));
            assertTrue(List.of(first.outboxId(), second.outboxId()).contains(secondClaims.getFirst().outboxId()));
        } finally {
            releaseHolder.countDown();
            executor.shutdown();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
                assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS),
                        "Outbox claim worker did not terminate");
            }
        }
        if (holder != null) {
            holder.get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void activeLeasesAreNotRecoveredAndExpiredLeasesReturnToDelayedRetry() {
        Fixture active = createFixture();
        Fixture expired = createFixture();
        setState(active, "PROCESSING", 7, "CURRENT_TIMESTAMP + INTERVAL '5 minutes'",
                "CURRENT_TIMESTAMP + INTERVAL '10 minutes'", "NULL");
        setState(expired, "PROCESSING", 4, "CURRENT_TIMESTAMP - INTERVAL '1 minute'",
                "CURRENT_TIMESTAMP - INTERVAL '1 second'", "NULL");

        int recovered = claimService.recoverExpiredLeases(10);

        assertEquals(1, recovered);
        OutboxState activeState = readState(active.outboxId());
        assertEquals(InvitationEmailOutboxStatus.PROCESSING, activeState.status());
        assertEquals(7, activeState.attemptCount());
        OutboxState expiredState = readState(expired.outboxId());
        assertEquals(InvitationEmailOutboxStatus.RETRY, expiredState.status());
        assertEquals(4, expiredState.attemptCount());
        assertNull(expiredState.leaseExpiresAt());
        assertTrue(expiredState.nextAttemptAt().isAfter(Instant.now()));
    }

    @Test
    void attemptNumberFencesOutStaleWorkerAfterExpiredClaimIsReclaimed() {
        Fixture fixture = createFixture();
        ClaimedInvitationEmailOutbox oldClaim = claimService.claimEligible(1, TEST_LEASE).getFirst();
        setState(fixture, "PROCESSING", oldClaim.attemptNumber(),
                "CURRENT_TIMESTAMP - INTERVAL '1 second'",
                "CURRENT_TIMESTAMP - INTERVAL '1 second'", "NULL");

        assertEquals(1, claimService.recoverExpiredLeases(1));
        entityManagerClearRetryTimeForTest(fixture);
        ClaimedInvitationEmailOutbox currentClaim = claimService.claimEligible(1, TEST_LEASE).getFirst();
        assertEquals(oldClaim.attemptNumber() + 1, currentClaim.attemptNumber());

        assertFalse(claimService.cancelIfCurrentClaim(oldClaim));
        assertFalse(claimService.markSent(oldClaim, "stale-provider-id"));
        assertFalse(claimService.markFailed(oldClaim));
        assertFalse(claimService.markRetryableFailure(
                oldClaim,
                Duration.ofSeconds(30),
                8
        ));
        OutboxState afterStaleCompletion = readState(fixture.outboxId());
        assertEquals(InvitationEmailOutboxStatus.PROCESSING, afterStaleCompletion.status());
        assertEquals(currentClaim.attemptNumber(), afterStaleCompletion.attemptCount());

        assertTrue(claimService.markSent(currentClaim, "provider-message-id"));
        OutboxState sent = readState(fixture.outboxId());
        assertEquals(InvitationEmailOutboxStatus.SENT, sent.status());
        assertNull(sent.encryptionKeyId());
        assertFalse(sent.ciphertextPresent());
        assertFalse(sent.noncePresent());
    }

    @Test
    void manualResendGenerationFencesOutStaleClaim() {
        Fixture fixture = createFixture();
        ClaimedInvitationEmailOutbox oldClaim =
        claimService.claimEligible(1, TEST_LEASE).getFirst();

assertEquals(fixture.outboxId(), oldClaim.outboxId());
assertEquals(1, oldClaim.attemptNumber());
assertEquals(0, oldClaim.deliveryGeneration());

assertTrue(claimService.markFailed(oldClaim));
        OutboxState failed = readState(fixture.outboxId());
        assertEquals(InvitationEmailOutboxStatus.FAILED, failed.status());
        assertEquals(1, failed.attemptCount());
        assertEquals(0, failed.deliveryGeneration());
        assertEquals(1, failed.attemptsInDeliveryGeneration());
        assertTrue(failed.ciphertextPresent());
        assertTrue(failed.noncePresent());
        assertEquals("test-key-v1", failed.encryptionKeyId());

        boolean resendQueued = inTransaction(() -> {
            InvitationEmailOutbox outbox = entityManager.find(
                    InvitationEmailOutbox.class,
                    fixture.outboxId()
            );
            return outbox.queueManualResend(Instant.now());
        });
        assertTrue(resendQueued);

        OutboxState afterResend = readState(fixture.outboxId());
        assertEquals(InvitationEmailOutboxStatus.QUEUED, afterResend.status());
        assertEquals(1, afterResend.attemptCount());
        assertEquals(1, afterResend.deliveryGeneration());
        assertEquals(0, afterResend.attemptsInDeliveryGeneration());
        assertTrue(afterResend.ciphertextPresent());
        assertTrue(afterResend.noncePresent());
        assertEquals("test-key-v1", afterResend.encryptionKeyId());

        ClaimedInvitationEmailOutbox currentClaim = claimService.claimEligible(1, TEST_LEASE).getFirst();
        assertEquals(fixture.outboxId(), currentClaim.outboxId());
        assertEquals(2, currentClaim.attemptNumber());
        assertEquals(1, currentClaim.deliveryGeneration());

        OutboxState afterClaim = readState(fixture.outboxId());
        assertEquals(InvitationEmailOutboxStatus.PROCESSING, afterClaim.status());
        assertEquals(2, afterClaim.attemptCount());
        assertEquals(1, afterClaim.deliveryGeneration());
        assertEquals(1, afterClaim.attemptsInDeliveryGeneration());

        assertFalse(claimService.cancelIfCurrentClaim(oldClaim));
        assertFalse(claimService.markSent(oldClaim, "stale-provider-id"));
        assertFalse(claimService.markFailed(oldClaim));
        assertFalse(claimService.markRetryableFailure(
                oldClaim,
                Duration.ofSeconds(30),
                8
        ));
        OutboxState afterStaleAttempts = readState(fixture.outboxId());
        assertEquals(InvitationEmailOutboxStatus.PROCESSING, afterStaleAttempts.status());
        assertEquals(2, afterStaleAttempts.attemptCount());
        assertEquals(1, afterStaleAttempts.deliveryGeneration());

        assertTrue(claimService.markSent(currentClaim, "current-provider-id"));
        OutboxState sent = readState(fixture.outboxId());
        assertEquals(InvitationEmailOutboxStatus.SENT, sent.status());
        assertNull(sent.encryptionKeyId());
        assertFalse(sent.ciphertextPresent());
        assertFalse(sent.noncePresent());
    }

    @Test
    void deliveryDataIsUnavailableForTerminalOrExpiredInvitations() {
        for (OrganizationInvitationStatus status : List.of(
                OrganizationInvitationStatus.REVOKED,
                OrganizationInvitationStatus.ACCEPTED,
                OrganizationInvitationStatus.EXPIRED
        )) {
            Fixture fixture = createFixture();
            ClaimedInvitationEmailOutbox claim =
                    claimService.claimEligible(1, TEST_LEASE).getFirst();
            makeInvitationUnavailable(fixture, status);

            assertTrue(deliveryDataService.loadForClaim(claim).isEmpty(), status.name());
        }

        Fixture expiring = createFixture();
        ClaimedInvitationEmailOutbox expiringClaim =
                claimService.claimEligible(1, TEST_LEASE).getFirst();
        boolean loadedAtExpiry = inTransaction(() -> {
            entityManager.createNativeQuery("""
                            UPDATE organization_invitations
                            SET expires_at = CURRENT_TIMESTAMP
                            WHERE id = :id
                            """)
                    .setParameter("id", expiring.invitationId())
                    .executeUpdate();
            return deliveryDataService.loadForClaim(expiringClaim).isPresent();
        });
        assertFalse(loadedAtExpiry);
    }

    @Test
    void invalidCurrentClaimIsCancelledAndEncryptedMaterialIsCleared() {
        Fixture fixture = createFixture();
        ClaimedInvitationEmailOutbox claim = claimService.claimEligible(1, TEST_LEASE).getFirst();
        makeInvitationUnavailable(fixture, OrganizationInvitationStatus.REVOKED);

        assertTrue(claimService.cancelIfCurrentClaim(claim));

        OutboxState state = readState(fixture.outboxId());
        assertEquals(InvitationEmailOutboxStatus.CANCELLED, state.status());
        assertNull(state.leaseExpiresAt());
        assertNull(state.encryptionKeyId());
        assertFalse(state.ciphertextPresent());
        assertFalse(state.noncePresent());
        assertFalse(claimService.markSent(claim, "late-provider-id"));
        assertFalse(claimService.markFailed(claim));
        assertFalse(claimService.markRetryableFailure(
                claim,
                Duration.ofSeconds(30),
                8
        ));
        assertEquals(InvitationEmailOutboxStatus.CANCELLED, readState(fixture.outboxId()).status());
    }

    @Test
    void expiredLeaseForInvalidInvitationIsCancelledInsteadOfRetried() {
        for (OrganizationInvitationStatus status : List.of(
                OrganizationInvitationStatus.REVOKED,
                OrganizationInvitationStatus.ACCEPTED,
                OrganizationInvitationStatus.EXPIRED
        )) {
            Fixture fixture = createFixture();
            ClaimedInvitationEmailOutbox claim =
                    claimService.claimEligible(1, TEST_LEASE).getFirst();
            makeInvitationUnavailable(fixture, status);
            setState(
                    fixture,
                    "PROCESSING",
                    claim.attemptNumber(),
                    "CURRENT_TIMESTAMP - INTERVAL '1 minute'",
                    "CURRENT_TIMESTAMP - INTERVAL '1 second'",
                    "NULL"
            );

            assertEquals(1, claimService.recoverExpiredLeases(1), status.name());
            OutboxState state = readState(fixture.outboxId());
            assertEquals(InvitationEmailOutboxStatus.CANCELLED, state.status(), status.name());
            assertNull(state.leaseExpiresAt());
            assertNull(state.encryptionKeyId());
            assertFalse(state.ciphertextPresent());
            assertFalse(state.noncePresent());
        }
    }

    @Test
    void deliveryDataIsLoadedAsAnImmutableSnapshotOnlyForTheCurrentLease() {
        Fixture fixture = createFixture();
        ClaimedInvitationEmailOutbox claim = claimService.claimEligible(1, TEST_LEASE).getFirst();

        InvitationEmailDeliveryData data = deliveryDataService.loadForClaim(claim).orElseThrow();

        assertEquals(fixture.outboxId(), data.outboxId());
        assertEquals(fixture.invitationId(), data.invitationId());
        assertEquals(fixture.recipientEmail(), data.recipientEmail());
        assertEquals(
                new InvitationEncryptionContext(fixture.outboxId(), fixture.invitationId()),
                data.encryptionContext()
        );
        byte[] ciphertext = data.tokenCiphertext();
        ciphertext[0] ^= 0x01;
        assertFalse(java.util.Arrays.equals(ciphertext, data.tokenCiphertext()));

        assertTrue(claimService.markRetryableFailure(
                claim,
                Duration.ofMinutes(1),
                8
        ));
        assertTrue(deliveryDataService.loadForClaim(claim).isEmpty());
    }

    @Test
    void retryableFailureUsesFencingAndExhaustionMovesToFailed() {
        Fixture fixture = createFixture();
        ClaimedInvitationEmailOutbox firstClaim =
                claimService.claimEligible(1, TEST_LEASE).getFirst();

        assertTrue(claimService.markRetryableFailure(
                firstClaim,
                Duration.ofSeconds(30),
                2
        ));
        OutboxState retryState = readState(fixture.outboxId());
        assertEquals(InvitationEmailOutboxStatus.RETRY, retryState.status());
        assertTrue(retryState.nextAttemptAt().isAfter(Instant.now()));
        assertTrue(retryState.ciphertextPresent());

        setState(
                fixture,
                "RETRY",
                1,
                "CURRENT_TIMESTAMP - INTERVAL '1 second'",
                "NULL",
                "NULL"
        );
        ClaimedInvitationEmailOutbox secondClaim =
                claimService.claimEligible(1, TEST_LEASE).getFirst();
        assertFalse(claimService.markRetryableFailure(
                firstClaim,
                Duration.ofSeconds(30),
                2
        ));
        assertTrue(claimService.markRetryableFailure(
                secondClaim,
                Duration.ofSeconds(30),
                2
        ));

        OutboxState failedState = readState(fixture.outboxId());
        assertEquals(InvitationEmailOutboxStatus.FAILED, failedState.status());
        assertNull(failedState.leaseExpiresAt());
        assertTrue(failedState.ciphertextPresent());
        assertTrue(failedState.noncePresent());
        assertEquals("test-key-v1", failedState.encryptionKeyId());
    }

    @Test
    void expiredLeaseAtMaximumAttemptsMovesDirectlyToFailed() {
        Fixture fixture = createFixture();
        claimService.claimEligible(1, TEST_LEASE);
        setState(
                fixture,
                "PROCESSING",
                2,
                "CURRENT_TIMESTAMP - INTERVAL '1 second'",
                "CURRENT_TIMESTAMP - INTERVAL '1 second'",
                "NULL"
        );

        assertEquals(1, claimService.recoverExpiredLeases(1, 2));

        OutboxState state = readState(fixture.outboxId());
        assertEquals(InvitationEmailOutboxStatus.FAILED, state.status());
        assertNull(state.leaseExpiresAt());
        assertTrue(state.ciphertextPresent());
        assertTrue(state.noncePresent());
        assertEquals("test-key-v1", state.encryptionKeyId());
    }

    @Test
    void currentClaimCanBeMarkedFailedWithoutClearingEncryptedMaterial() {
        Fixture fixture = createFixture();
        ClaimedInvitationEmailOutbox claim = claimService.claimEligible(1, TEST_LEASE).getFirst();

        assertTrue(claimService.markFailed(claim));

        OutboxState failed = readState(fixture.outboxId());
        assertEquals(InvitationEmailOutboxStatus.FAILED, failed.status());
        assertNull(failed.leaseExpiresAt());
        assertTrue(failed.ciphertextPresent());
        assertTrue(failed.noncePresent());
        assertEquals("test-key-v1", failed.encryptionKeyId());
    }

    @Test
    void concurrentRecoveryAndClaimLeaveRecordInAConsistentState() throws Exception {
        Fixture fixture = createFixture();
        setState(fixture, "PROCESSING", 3, "CURRENT_TIMESTAMP - INTERVAL '1 minute'",
                "CURRENT_TIMESTAMP - INTERVAL '1 minute'", "NULL");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "outbox-recovery-claim-test-worker");
            thread.setDaemon(true);
            return thread;
        });
        try {
            Future<Integer> recovery = executor.submit(() -> {
                await(start);
                return claimService.recoverExpiredLeases(1);
            });
            Future<List<ClaimedInvitationEmailOutbox>> claim = executor.submit(() -> {
                await(start);
                return claimService.claimEligible(1, TEST_LEASE);
            });
            start.countDown();
            int recovered = recovery.get(5, TimeUnit.SECONDS);
            List<ClaimedInvitationEmailOutbox> claims = claim.get(5, TimeUnit.SECONDS);
            assertEquals(1, recovered);
            assertTrue(claims.isEmpty(), "A claim must not see the expired row before recovery commits");
            assertTrue(List.of(InvitationEmailOutboxStatus.RETRY, InvitationEmailOutboxStatus.PROCESSING)
                    .contains(readState(fixture.outboxId()).status()));
        } finally {
            start.countDown();
            executor.shutdown();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
                assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS),
                        "Outbox recovery/claim workers did not terminate");
            }
        }
    }

    @Test
    void transactionRollbackDoesNotLeavePartialClaim() {
        Fixture fixture = createFixture();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertEquals(1, claimService.claimEligible(1, TEST_LEASE).size());
            status.setRollbackOnly();
        });

        OutboxState state = readState(fixture.outboxId());
        assertEquals(InvitationEmailOutboxStatus.QUEUED, state.status());
        assertEquals(0, state.attemptCount());
        assertNull(state.leaseExpiresAt());
    }

    @Test
    void invalidBatchSizesAndLeaseDurationsAreRejectedBeforeQuerying() {
        assertThrows(IllegalArgumentException.class, () -> claimService.claimEligible(0, TEST_LEASE));
        assertThrows(IllegalArgumentException.class, () -> claimService.claimEligible(101, TEST_LEASE));
        assertThrows(IllegalArgumentException.class,
                () -> claimService.claimEligible(1, Duration.ofSeconds(9)));
        assertThrows(IllegalArgumentException.class,
                () -> claimService.claimEligible(1, Duration.ofMinutes(31)));
        assertThrows(IllegalArgumentException.class,
                () -> claimService.claimEligible(1, null));
    }

    private Fixture createFixture() {
        Fixture fixture = inTransaction(() -> {
            User inviter = BeanUtils.instantiateClass(User.class);
            ReflectionTestUtils.setField(inviter, "email", "claim-" + UUID.randomUUID() + "@example.com");
            ReflectionTestUtils.setField(inviter, "passwordHash", "test-password-hash");
            Organization organization = BeanUtils.instantiateClass(Organization.class);
            ReflectionTestUtils.setField(organization, "name", "Outbox Claim Test Organization");
            ReflectionTestUtils.setField(organization, "slug", "claim-" + UUID.randomUUID());
            ReflectionTestUtils.setField(organization, "status", OrganizationStatus.ACTIVE);
            entityManager.persist(inviter);
            entityManager.persist(organization);
            entityManager.flush();

            String recipientEmail = "invitee-" + UUID.randomUUID() + "@example.com";
            OrganizationInvitation invitation = OrganizationInvitation.create(
                    organization,
                    inviter,
                    recipientEmail,
                    UUID.randomUUID().toString().replace("-", "")
                            + UUID.randomUUID().toString().replace("-", ""),
                    Instant.now().plus(Duration.ofDays(7))
            );
            entityManager.persist(invitation);
            entityManager.flush();

            UUID userId = inviter.getId();
            UUID organizationId = organization.getId();

            UUID outboxId = UUID.randomUUID();
            InvitationEncryptionContext context = new InvitationEncryptionContext(outboxId, invitation.getId());
            InvitationEncryptionProperties properties = new InvitationEncryptionProperties();
            properties.setActiveKeyId("test-key-v1");
            properties.setActiveKeyBase64(Base64.getEncoder().encodeToString(new byte[32]));
            InvitationTokenEncryptionService encryptionService =
                    new InvitationTokenEncryptionService(properties);
            var encrypted = encryptionService.encrypt(context, "test-token-value");
            InvitationEmailOutbox outbox = InvitationEmailOutbox.queued(
                    context,
                    invitation,
                    encrypted,
                    Instant.now().minusSeconds(1)
            );
            entityManager.persist(outbox);
            entityManager.flush();
            return new Fixture(
                    outboxId,
                    invitation.getId(),
                    organizationId,
                    userId,
                    recipientEmail
            );
        });
        fixtures.add(fixture);
        return fixture;
    }

    private void setState(
            Fixture fixture,
            String status,
            int attempts,
            String nextAttemptSql,
            String leaseSql,
            String providerMessageIdSql
    ) {
        inTransaction(() -> {
            entityManager.createNativeQuery("""
                            UPDATE invitation_email_outbox
                            SET status = :status,
                                attempt_count = :attempts,
                                attempts_in_delivery_generation = :attempts,
                                next_attempt_at = %s,
                                lease_expires_at = %s,
                                provider_message_id = %s,
                                token_ciphertext = CASE WHEN :status = 'SENT' THEN NULL ELSE token_ciphertext END,
                                encryption_nonce = CASE WHEN :status = 'SENT' THEN NULL ELSE encryption_nonce END,
                                encryption_key_id = CASE WHEN :status = 'SENT' THEN NULL ELSE encryption_key_id END
                            WHERE id = :id
                            """.formatted(nextAttemptSql, leaseSql, providerMessageIdSql))
                    .setParameter("status", status)
                    .setParameter("attempts", attempts)
                    .setParameter("id", fixture.outboxId())
                    .executeUpdate();
            return null;
        });
    }

    private void makeInvitationUnavailable(
            Fixture fixture,
            OrganizationInvitationStatus status
    ) {
        inTransaction(() -> {
            OrganizationInvitation invitation =
                    entityManager.find(OrganizationInvitation.class, fixture.invitationId());
            switch (status) {
                case ACCEPTED -> invitation.accept(Instant.now());
                case REVOKED -> invitation.revoke(Instant.now());
                case EXPIRED -> {
                    entityManager.createNativeQuery("""
                                    UPDATE organization_invitations
                                    SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1 second'
                                    WHERE id = :id
                                    """)
                            .setParameter("id", fixture.invitationId())
                            .executeUpdate();
                    entityManager.refresh(invitation);
                    invitation.expire(invitation.getExpiresAt().plusMillis(1));
                }
                default -> throw new IllegalArgumentException(
                        "Invitation status must be terminal"
                );
            }
            return null;
        });
    }

    private void entityManagerClearRetryTimeForTest(Fixture fixture) {
        inTransaction(() -> {
            entityManager.createNativeQuery("""
                            UPDATE invitation_email_outbox
                            SET next_attempt_at = CURRENT_TIMESTAMP - INTERVAL '1 second'
                            WHERE id = :id AND status = 'RETRY'
                            """)
                    .setParameter("id", fixture.outboxId())
                    .executeUpdate();
            return null;
        });
    }

    private OutboxState readState(UUID id) {
        return inTransaction(() -> {
            InvitationEmailOutbox outbox = entityManager.find(InvitationEmailOutbox.class, id);
            return new OutboxState(
                    outbox.getId(),
                    outbox.getStatus(),
                    outbox.getAttemptCount(),
                    outbox.getLeaseExpiresAt(),
                    outbox.getNextAttemptAt(),
                    outbox.getEncryptionKeyId(),
                    outbox.getTokenCiphertext() != null,
                    outbox.getEncryptionNonce() != null,
                    outbox.getDeliveryGeneration(),
                    outbox.getAttemptsInDeliveryGeneration()
            );
        });
    }

    private <T> T inTransaction(java.util.function.Supplier<T> action) {
        return new TransactionTemplate(transactionManager).execute(status -> action.get());
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for outbox test coordination");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Outbox test coordination was interrupted");
        }
    }

    private record Fixture(
            UUID outboxId,
            UUID invitationId,
            UUID organizationId,
            UUID userId,
            String recipientEmail
    ) {
    }

    private record OutboxState(
            UUID id,
            InvitationEmailOutboxStatus status,
            int attemptCount,
            Instant leaseExpiresAt,
            Instant nextAttemptAt,
            String encryptionKeyId,
            boolean ciphertextPresent,
            boolean noncePresent,
            int deliveryGeneration,
            int attemptsInDeliveryGeneration
    ) {
    }
}

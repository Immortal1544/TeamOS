package com.teamos.membership.entity;

import com.teamos.membership.crypto.InvitationEncryptionContext;
import com.teamos.membership.crypto.InvitationEncryptionProperties;
import com.teamos.membership.crypto.InvitationTokenEncryptionService;
import com.teamos.membership.crypto.InvitationTokenEncryptionService.EncryptedInvitationToken;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InvitationEmailOutboxTest {

    @Test
    void queuedOutboxStartsWithZeroAttemptsAndCopiesEncryptedMaterial() {
        UUID outboxId = UUID.randomUUID();
        UUID invitationId = UUID.randomUUID();
        InvitationEncryptionContext context = new InvitationEncryptionContext(outboxId, invitationId);
        OrganizationInvitation invitation = mock(OrganizationInvitation.class);
        when(invitation.getId()).thenReturn(invitationId);
        EncryptedInvitationToken encryptedToken = encryptionService().encrypt(context, "raw-token");
        byte[] exposedNonce = encryptedToken.nonce();
        byte[] exposedCiphertext = encryptedToken.ciphertext();
        exposedNonce[0] ^= 0x01;
        exposedCiphertext[0] ^= 0x01;
        InvitationEmailOutbox outbox = InvitationEmailOutbox.queued(
                context,
                invitation,
                encryptedToken,
                Instant.parse("2026-01-01T00:00:00Z")
        );

        assertEquals(InvitationEmailOutboxStatus.QUEUED, outbox.getStatus());
        assertEquals(0, outbox.getAttemptCount());
        assertEquals("key-v1", outbox.getEncryptionKeyId());
        assertEquals(context, outbox.getEncryptionContext());
        assertNull(outbox.getLeaseExpiresAt());
        assertNull(outbox.getProviderMessageId());
        assertArrayEquals(encryptedToken.nonce(), outbox.getEncryptionNonce());
        assertArrayEquals(encryptedToken.ciphertext(), outbox.getTokenCiphertext());
    }

    @Test
    void acceptsPayloadProducedByTheEncryptionService() {
        UUID outboxId = UUID.randomUUID();
        UUID invitationId = UUID.randomUUID();
        InvitationEncryptionContext context = new InvitationEncryptionContext(outboxId, invitationId);
        OrganizationInvitation invitation = mock(OrganizationInvitation.class);
        when(invitation.getId()).thenReturn(invitationId);
        EncryptedInvitationToken encrypted = encryptionService().encrypt(context, "raw-token");

        InvitationEmailOutbox.queued(context, invitation, encrypted, Instant.now());
    }

    @Test
    void rejectsEncryptionContextDifferentFromPersistedOutboxContext() {
        UUID invitationId = UUID.randomUUID();
        InvitationEncryptionContext encryptedContext = new InvitationEncryptionContext(
                UUID.randomUUID(),
                invitationId
        );
        InvitationEncryptionContext persistedContext = new InvitationEncryptionContext(
                UUID.randomUUID(),
                invitationId
        );
        OrganizationInvitation invitation = mock(OrganizationInvitation.class);
        when(invitation.getId()).thenReturn(invitationId);
        EncryptedInvitationToken encrypted = encryptionService().encrypt(
                encryptedContext,
                "raw-token"
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> InvitationEmailOutbox.queued(
                        persistedContext,
                        invitation,
                        encrypted,
                        Instant.now()
                )
        );
    }

    @Test
    void rejectsMismatchedInvitationIdBeforeOutboxCanBePersisted() {
        InvitationEncryptionContext context = new InvitationEncryptionContext(
                UUID.randomUUID(),
                UUID.randomUUID()
        );
        OrganizationInvitation invitation = mock(OrganizationInvitation.class);
        when(invitation.getId()).thenReturn(UUID.randomUUID());
        EncryptedInvitationToken encrypted = encryptionService().encrypt(context, "raw-token");

        assertThrows(
                IllegalArgumentException.class,
                () -> InvitationEmailOutbox.queued(
                        context,
                        invitation,
                        encrypted,
                        Instant.now()
                )
        );
    }

    @Test
    void retryTransitionRequiresCurrentLeaseAndRetainsEncryptedMaterial() {
        UUID outboxId = UUID.randomUUID();
        UUID invitationId = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        InvitationEncryptionContext context = new InvitationEncryptionContext(outboxId, invitationId);
        OrganizationInvitation invitation = mock(OrganizationInvitation.class);
        when(invitation.getId()).thenReturn(invitationId);
        EncryptedInvitationToken encrypted = encryptionService().encrypt(context, "raw-token");
        InvitationEmailOutbox outbox = InvitationEmailOutbox.queued(
                context,
                invitation,
                encrypted,
                now.minusSeconds(1)
        );
        outbox.claim(now, now.plusSeconds(60));

        assertFalse(outbox.markRetryableFailure(
                2,
                now,
                now.plusSeconds(30),
                8
        ));
        assertTrue(outbox.markRetryableFailure(
                1,
                now,
                now.plusSeconds(30),
                8
        ));

        assertEquals(InvitationEmailOutboxStatus.RETRY, outbox.getStatus());
        assertEquals(now.plusSeconds(30), outbox.getNextAttemptAt());
        assertNull(outbox.getLeaseExpiresAt());
        assertEquals("key-v1", outbox.getEncryptionKeyId());
        assertArrayEquals(encrypted.nonce(), outbox.getEncryptionNonce());
        assertArrayEquals(encrypted.ciphertext(), outbox.getTokenCiphertext());
    }

    @Test
    void retryTransitionMarksMaximumAttemptFailedWithoutDiscardingCiphertext() {
        UUID outboxId = UUID.randomUUID();
        UUID invitationId = UUID.randomUUID();
        Instant firstNow = Instant.parse("2026-01-01T00:00:00Z");
        InvitationEncryptionContext context = new InvitationEncryptionContext(outboxId, invitationId);
        OrganizationInvitation invitation = mock(OrganizationInvitation.class);
        when(invitation.getId()).thenReturn(invitationId);
        EncryptedInvitationToken encrypted = encryptionService().encrypt(context, "raw-token");
        InvitationEmailOutbox outbox = InvitationEmailOutbox.queued(
                context,
                invitation,
                encrypted,
                firstNow.minusSeconds(1)
        );
        outbox.claim(firstNow, firstNow.plusSeconds(60));
        assertTrue(outbox.markRetryableFailure(
                1,
                firstNow,
                firstNow.plusSeconds(30),
                2
        ));
        Instant secondNow = firstNow.plusSeconds(31);
        outbox.claim(secondNow, secondNow.plusSeconds(60));

        assertTrue(outbox.markRetryableFailure(
                2,
                secondNow,
                secondNow.plusSeconds(30),
                2
        ));

        assertEquals(InvitationEmailOutboxStatus.FAILED, outbox.getStatus());
        assertNull(outbox.getLeaseExpiresAt());
        assertEquals("key-v1", outbox.getEncryptionKeyId());
        assertArrayEquals(encrypted.nonce(), outbox.getEncryptionNonce());
        assertArrayEquals(encrypted.ciphertext(), outbox.getTokenCiphertext());
    }

    @Test
    void cancellingProcessingOutboxClearsEncryptedMaterialAndLease() {
        UUID outboxId = UUID.randomUUID();
        UUID invitationId = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        InvitationEncryptionContext context = new InvitationEncryptionContext(outboxId, invitationId);
        OrganizationInvitation invitation = mock(OrganizationInvitation.class);
        when(invitation.getId()).thenReturn(invitationId);
        EncryptedInvitationToken encrypted = encryptionService().encrypt(context, "raw-token");
        InvitationEmailOutbox outbox = InvitationEmailOutbox.queued(
                context,
                invitation,
                encrypted,
                now.minusSeconds(1)
        );
        outbox.claim(now, now.plusSeconds(60));

        assertTrue(outbox.cancelDelivery());

        assertEquals(InvitationEmailOutboxStatus.CANCELLED, outbox.getStatus());
        assertNull(outbox.getLeaseExpiresAt());
        assertNull(outbox.getEncryptionKeyId());
        assertNull(outbox.getEncryptionNonce());
        assertNull(outbox.getTokenCiphertext());
        assertFalse(outbox.cancelDelivery());
    }

    @Test
    void sentOutboxCannotBeCancelled() {
        UUID outboxId = UUID.randomUUID();
        UUID invitationId = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        InvitationEncryptionContext context = new InvitationEncryptionContext(outboxId, invitationId);
        OrganizationInvitation invitation = mock(OrganizationInvitation.class);
        when(invitation.getId()).thenReturn(invitationId);
        EncryptedInvitationToken encrypted = encryptionService().encrypt(context, "raw-token");
        InvitationEmailOutbox outbox = InvitationEmailOutbox.queued(
                context,
                invitation,
                encrypted,
                now.minusSeconds(1)
        );
        outbox.claim(now, now.plusSeconds(60));
        assertTrue(outbox.markSent(1, now.plusSeconds(1), "provider-id"));

        assertFalse(outbox.cancelDelivery());

        assertEquals(InvitationEmailOutboxStatus.SENT, outbox.getStatus());
        assertEquals("provider-id", outbox.getProviderMessageId());
    }

    @Test
    void failedOutboxCannotBeCancelled() {
        UUID outboxId = UUID.randomUUID();
        UUID invitationId = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        InvitationEncryptionContext context = new InvitationEncryptionContext(outboxId, invitationId);
        OrganizationInvitation invitation = mock(OrganizationInvitation.class);
        when(invitation.getId()).thenReturn(invitationId);
        EncryptedInvitationToken encrypted = encryptionService().encrypt(context, "raw-token");
        InvitationEmailOutbox outbox = InvitationEmailOutbox.queued(
                context,
                invitation,
                encrypted,
                now.minusSeconds(1)
        );
        outbox.claim(now, now.plusSeconds(60));
        assertTrue(outbox.markFailed(1, now.plusSeconds(1)));

        assertFalse(outbox.cancelDelivery());

        assertEquals(InvitationEmailOutboxStatus.FAILED, outbox.getStatus());
        assertNull(outbox.getLeaseExpiresAt());
        assertEquals("key-v1", outbox.getEncryptionKeyId());
        assertArrayEquals(encrypted.nonce(), outbox.getEncryptionNonce());
        assertArrayEquals(encrypted.ciphertext(), outbox.getTokenCiphertext());
    }

    @Test
    void manualResendStartsANewDeliveryGenerationWithoutResettingClaimFencing() {
        UUID outboxId = UUID.randomUUID();
        UUID invitationId = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        InvitationEncryptionContext context = new InvitationEncryptionContext(outboxId, invitationId);
        OrganizationInvitation invitation = mock(OrganizationInvitation.class);
        when(invitation.getId()).thenReturn(invitationId);
        EncryptedInvitationToken encrypted = encryptionService().encrypt(context, "raw-token");
        InvitationEmailOutbox outbox = InvitationEmailOutbox.queued(
                context,
                invitation,
                encrypted,
                now.minusSeconds(1)
        );
        outbox.claim(now, now.plusSeconds(60));
        assertTrue(outbox.markFailed(1, now.plusSeconds(1)));

        assertTrue(outbox.queueManualResend(now.plusSeconds(2)));
        assertEquals(InvitationEmailOutboxStatus.QUEUED, outbox.getStatus());
        assertEquals(1, outbox.getAttemptCount());
        assertEquals(0, outbox.getAttemptsInDeliveryGeneration());
        assertEquals(1, outbox.getDeliveryGeneration());
        assertEquals(now.plusSeconds(2), outbox.getNextAttemptAt());
        assertNull(outbox.getLeaseExpiresAt());
        assertArrayEquals(encrypted.nonce(), outbox.getEncryptionNonce());
        assertArrayEquals(encrypted.ciphertext(), outbox.getTokenCiphertext());

        outbox.claim(now.plusSeconds(3), now.plusSeconds(63));
        assertEquals(2, outbox.getAttemptCount());
        assertEquals(1, outbox.getAttemptsInDeliveryGeneration());
        assertEquals(1, outbox.getDeliveryGeneration());
    }

    @Test
    void onlyFailedOutboxCanBeQueuedForManualResend() {
        UUID outboxId = UUID.randomUUID();
        UUID invitationId = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        InvitationEncryptionContext context = new InvitationEncryptionContext(outboxId, invitationId);
        OrganizationInvitation invitation = mock(OrganizationInvitation.class);
        when(invitation.getId()).thenReturn(invitationId);
        EncryptedInvitationToken encrypted = encryptionService().encrypt(context, "raw-token");
        InvitationEmailOutbox outbox = InvitationEmailOutbox.queued(
                context,
                invitation,
                encrypted,
                now.minusSeconds(1)
        );

        assertFalse(outbox.queueManualResend(now));
        assertEquals(InvitationEmailOutboxStatus.QUEUED, outbox.getStatus());

        outbox.claim(now, now.plusSeconds(60));
        assertTrue(outbox.markRetryableFailure(1, now, now.plusSeconds(30), 8));
        assertFalse(outbox.queueManualResend(now.plusSeconds(1)));
        assertEquals(InvitationEmailOutboxStatus.RETRY, outbox.getStatus());

        assertTrue(outbox.claim(now.plusSeconds(31), now.plusSeconds(91))
                .isAfter(now.plusSeconds(31)));
        assertFalse(outbox.queueManualResend(now.plusSeconds(32)));
        assertEquals(InvitationEmailOutboxStatus.PROCESSING, outbox.getStatus());
    }

    private InvitationTokenEncryptionService encryptionService() {
        InvitationEncryptionProperties properties = new InvitationEncryptionProperties();
        properties.setActiveKeyId("key-v1");
        properties.setActiveKeyBase64(Base64.getEncoder().encodeToString(new byte[32]));
        return new InvitationTokenEncryptionService(properties);
    }
}

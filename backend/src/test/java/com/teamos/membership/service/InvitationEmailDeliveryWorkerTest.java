package com.teamos.membership.service;

import com.teamos.membership.config.InvitationEmailProperties;
import com.teamos.membership.crypto.InvitationEncryptionContext;
import com.teamos.membership.crypto.InvitationTokenEncryptionService;
import com.teamos.membership.email.InvitationEmailBuilder;
import com.teamos.membership.email.InvitationEmailDeliveryData;
import com.teamos.membership.email.InvitationEmailDeliveryDataService;
import com.teamos.membership.email.InvitationEmailDeliveryMode;
import com.teamos.membership.email.ResendDeliveryException;
import com.teamos.membership.email.ResendEmailAdapter;
import com.teamos.membership.email.ResendEmailRequest;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InvitationEmailDeliveryWorkerTest {

    @Test
    void disabledModeDoesNotClaimOrSend() {
        Dependencies dependencies = dependencies(InvitationEmailDeliveryMode.DISABLED);
        dependencies.properties().setWorkerEnabled(false);

        dependencies.worker().runBatch();

        verifyNoInteractions(
                dependencies.claimService(),
                dependencies.deliveryDataService(),
                dependencies.encryptionService(),
                dependencies.resendEmailAdapter()
        );
    }

    @Test
    void testModeAlwaysUsesConfiguredResendTestRecipient() {
        Dependencies dependencies = dependencies(InvitationEmailDeliveryMode.RESEND_TEST);
        ClaimedInvitationEmailOutbox claim = claim(1, 2);
        enqueueOneClaim(dependencies, claim);
        when(dependencies.deliveryDataService().loadForClaim(claim))
                .thenReturn(Optional.of(deliveryData()));
        when(dependencies.encryptionService().decrypt(
                any(InvitationEncryptionContext.class),
                anyString(),
                any(byte[].class),
                any(byte[].class)
        )).thenReturn("raw-invitation-token");
        when(dependencies.resendEmailAdapter().send(
                any(),
                eq(claim.outboxId()),
                eq(claim.deliveryGeneration())
        ))
                .thenReturn("provider-id");
        when(dependencies.claimService().markSent(claim, "provider-id")).thenReturn(true);

        dependencies.worker().runBatch();

        org.mockito.ArgumentCaptor<ResendEmailRequest> request =
                org.mockito.ArgumentCaptor.forClass(ResendEmailRequest.class);
        verify(dependencies.resendEmailAdapter()).send(
                request.capture(),
                eq(claim.outboxId()),
                eq(claim.deliveryGeneration())
        );
        assertEquals(List.of("delivered@resend.dev"), request.getValue().to());
        assertFalse(request.getValue().text().contains("member@example.com"));
    }

    @Test
    void providerSuccessUsesFencedCompletionOutsideDatabaseTransaction() {
        Dependencies dependencies = dependencies(InvitationEmailDeliveryMode.RESEND_LIVE);
        ClaimedInvitationEmailOutbox claim = claim(1);
        enqueueOneClaim(dependencies, claim);
        when(dependencies.deliveryDataService().loadForClaim(claim))
                .thenReturn(Optional.of(deliveryData()));
        when(dependencies.encryptionService().decrypt(
                any(InvitationEncryptionContext.class),
                anyString(),
                any(byte[].class),
                any(byte[].class)
        )).thenReturn("raw-invitation-token");
        doAnswer(invocation -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return "provider-id";
        }).when(dependencies.resendEmailAdapter()).send(
                any(),
                eq(claim.outboxId()),
                eq(claim.deliveryGeneration())
        );
        when(dependencies.claimService().markSent(claim, "provider-id")).thenReturn(true);

        dependencies.worker().runBatch();

        verify(dependencies.claimService()).markSent(claim, "provider-id");
        verify(dependencies.claimService(), never()).markFailed(claim);
    }

    @Test
    void missingDeliveryDataCancelsAStillCurrentClaimWithoutCallingProvider() {
        Dependencies dependencies = dependencies(InvitationEmailDeliveryMode.RESEND_TEST);
        ClaimedInvitationEmailOutbox claim = claim(1);
        enqueueOneClaim(dependencies, claim);
        when(dependencies.deliveryDataService().loadForClaim(claim))
                .thenReturn(Optional.empty());
        when(dependencies.claimService().cancelIfCurrentClaim(claim)).thenReturn(true);

        dependencies.worker().runBatch();

        verify(dependencies.claimService()).cancelIfCurrentClaim(claim);
        verifyNoInteractions(dependencies.encryptionService(), dependencies.resendEmailAdapter());
    }

    @Test
    void missingDeliveryDataForStaleClaimDoesNotCancelOrSend() {
        Dependencies dependencies = dependencies(InvitationEmailDeliveryMode.RESEND_TEST);
        ClaimedInvitationEmailOutbox staleClaim = claim(1);
        enqueueOneClaim(dependencies, staleClaim);
        when(dependencies.deliveryDataService().loadForClaim(staleClaim))
                .thenReturn(Optional.empty());
        when(dependencies.claimService().cancelIfCurrentClaim(staleClaim)).thenReturn(false);

        dependencies.worker().runBatch();

        verify(dependencies.claimService()).cancelIfCurrentClaim(staleClaim);
        verify(dependencies.claimService(), never()).markSent(any(), anyString());
        verifyNoInteractions(dependencies.encryptionService(), dependencies.resendEmailAdapter());
    }

    @Test
    void retryableProviderErrorUsesFencedExponentialRetry() {
        Dependencies dependencies = dependencies(InvitationEmailDeliveryMode.RESEND_TEST);
        ClaimedInvitationEmailOutbox claim = claim(3);
        enqueueOneClaim(dependencies, claim);
        when(dependencies.deliveryDataService().loadForClaim(claim))
                .thenReturn(Optional.of(deliveryData()));
        when(dependencies.encryptionService().decrypt(
                any(InvitationEncryptionContext.class),
                anyString(),
                any(byte[].class),
                any(byte[].class)
        )).thenReturn("raw-invitation-token");
        doThrow(new ResendDeliveryException(
                ResendDeliveryException.Category.RETRYABLE,
                429,
                "Resend request should be retried"
        )).when(dependencies.resendEmailAdapter()).send(
                any(),
                eq(claim.outboxId()),
                eq(claim.deliveryGeneration())
        );

        dependencies.worker().runBatch();

        verify(dependencies.claimService()).markRetryableFailure(
                claim,
                Duration.ofSeconds(120),
                dependencies.properties().getMaximumAttempts()
        );
        verify(dependencies.claimService(), never()).markFailed(claim);
    }

    @Test
    void permanentProviderErrorUsesFencedFailureTransition() {
        Dependencies dependencies = dependencies(InvitationEmailDeliveryMode.RESEND_TEST);
        ClaimedInvitationEmailOutbox claim = claim(1);
        enqueueOneClaim(dependencies, claim);
        when(dependencies.deliveryDataService().loadForClaim(claim))
                .thenReturn(Optional.of(deliveryData()));
        when(dependencies.encryptionService().decrypt(
                any(InvitationEncryptionContext.class),
                anyString(),
                any(byte[].class),
                any(byte[].class)
        )).thenReturn("raw-invitation-token");
        doThrow(new ResendDeliveryException(
                ResendDeliveryException.Category.PERMANENT,
                400,
                "Resend rejected the request"
        )).when(dependencies.resendEmailAdapter()).send(
                any(),
                eq(claim.outboxId()),
                eq(claim.deliveryGeneration())
        );

        dependencies.worker().runBatch();

        verify(dependencies.claimService()).markFailed(claim);
        verify(dependencies.claimService(), never())
                .markRetryableFailure(any(), any(), anyInt());
    }

    @Test
    void retriesKeepTheSameRequestPayloadAndOutboxIdentity() {
        Dependencies dependencies = dependencies(InvitationEmailDeliveryMode.RESEND_TEST);
        ClaimedInvitationEmailOutbox firstClaim = claim(1);
        ClaimedInvitationEmailOutbox secondClaim = new ClaimedInvitationEmailOutbox(
                firstClaim.outboxId(),
                firstClaim.invitationId(),
                2,
                firstClaim.leaseExpiresAt().plusSeconds(120)
        );
        when(dependencies.claimService().claimEligible(
                1,
                Duration.ofSeconds(dependencies.properties().getLeaseDurationSeconds())
        )).thenReturn(List.of(firstClaim), List.of(secondClaim));
        when(dependencies.deliveryDataService().loadForClaim(any()))
                .thenReturn(Optional.of(deliveryData()));
        when(dependencies.encryptionService().decrypt(
                any(InvitationEncryptionContext.class),
                anyString(),
                any(byte[].class),
                any(byte[].class)
        )).thenReturn("raw-invitation-token");

        List<ResendEmailRequest> requests = new ArrayList<>();
        List<UUID> outboxIds = new ArrayList<>();
        List<Integer> deliveryGenerations = new ArrayList<>();
        doAnswer(invocation -> {
            requests.add(invocation.getArgument(0));
            outboxIds.add(invocation.getArgument(1));
            deliveryGenerations.add(invocation.getArgument(2));
            if (requests.size() == 1) {
                throw new ResendDeliveryException(
                        ResendDeliveryException.Category.RETRYABLE,
                        503,
                        "Resend request should be retried"
                );
            }
            return "provider-id";
        }).when(dependencies.resendEmailAdapter()).send(any(), any(), anyInt());
        when(dependencies.claimService().markSent(secondClaim, "provider-id")).thenReturn(true);

        dependencies.worker().runBatch();
        dependencies.worker().runBatch();

        assertEquals(2, requests.size());
        assertEquals(requests.get(0), requests.get(1));
        assertEquals(List.of(firstClaim.outboxId(), firstClaim.outboxId()), outboxIds);
        assertEquals(List.of(0, 0), deliveryGenerations);
    }

    @Test
    void databaseCompletionFailureAfterProviderAcceptancePropagates() {
        Dependencies dependencies = dependencies(InvitationEmailDeliveryMode.RESEND_LIVE);
        ClaimedInvitationEmailOutbox claim = claim(1);
        enqueueOneClaim(dependencies, claim);
        when(dependencies.deliveryDataService().loadForClaim(claim))
                .thenReturn(Optional.of(deliveryData()));
        when(dependencies.encryptionService().decrypt(
                any(InvitationEncryptionContext.class),
                anyString(),
                any(byte[].class),
                any(byte[].class)
        )).thenReturn("raw-invitation-token");
        when(dependencies.resendEmailAdapter().send(
                any(),
                eq(claim.outboxId()),
                eq(claim.deliveryGeneration())
        ))
                .thenReturn("provider-id");
        when(dependencies.claimService().markSent(claim, "provider-id"))
                .thenThrow(new IllegalStateException("database completion failed"));

        assertThrows(IllegalStateException.class, dependencies.worker()::runBatch);
        verify(dependencies.claimService(), never()).markRetryableFailure(any(), any(), anyInt());
        verify(dependencies.claimService(), never()).markFailed(claim);
    }

    @Test
    void staleCompletionDoesNotTriggerAnotherStateTransition() {
        Dependencies dependencies = dependencies(InvitationEmailDeliveryMode.RESEND_TEST);
        ClaimedInvitationEmailOutbox claim = claim(1);
        enqueueOneClaim(dependencies, claim);
        when(dependencies.deliveryDataService().loadForClaim(claim))
                .thenReturn(Optional.of(deliveryData()));
        when(dependencies.encryptionService().decrypt(
                any(InvitationEncryptionContext.class),
                anyString(),
                any(byte[].class),
                any(byte[].class)
        )).thenReturn("raw-invitation-token");
        when(dependencies.resendEmailAdapter().send(
                any(),
                eq(claim.outboxId()),
                eq(claim.deliveryGeneration())
        ))
                .thenReturn("provider-id");
        when(dependencies.claimService().markSent(claim, "provider-id")).thenReturn(false);

        dependencies.worker().runBatch();

        verify(dependencies.claimService()).markSent(claim, "provider-id");
        verify(dependencies.claimService(), never()).markRetryableFailure(any(), any(), anyInt());
        verify(dependencies.claimService(), never()).markFailed(claim);
    }

    @Test
    void exponentialRetryDelayIsCapped() {
        Dependencies dependencies = dependencies(InvitationEmailDeliveryMode.RESEND_TEST);

        assertEquals(Duration.ofSeconds(30), dependencies.worker().retryDelay(1));
        assertEquals(Duration.ofSeconds(60), dependencies.worker().retryDelay(2));
        assertEquals(Duration.ofSeconds(900), dependencies.worker().retryDelay(8));
        assertEquals(Duration.ofSeconds(900), dependencies.worker().retryDelay(20));
    }

    private static Dependencies dependencies(InvitationEmailDeliveryMode mode) {
        InvitationEmailProperties properties = new InvitationEmailProperties();
        properties.setMode(mode);
        properties.setWorkerEnabled(true);
        properties.setBatchSize(1);
        properties.setResendApiKey("test-api-key");
        properties.setSenderEmail("invites@example.com");
        properties.setSenderName("TeamOS");
        properties.setApplicationBaseUrl(URI.create(
                mode == InvitationEmailDeliveryMode.RESEND_LIVE
                        ? "https://teams.example"
                        : "http://localhost:5173"
        ));
        properties.setLiveDeliveryOptIn(mode == InvitationEmailDeliveryMode.RESEND_LIVE);
        properties.setAcceptanceFlowEnabled(mode == InvitationEmailDeliveryMode.RESEND_LIVE);

        InvitationEmailOutboxClaimService claimService =
                mock(InvitationEmailOutboxClaimService.class);
        InvitationEmailDeliveryDataService dataService =
                mock(InvitationEmailDeliveryDataService.class);
        InvitationTokenEncryptionService encryptionService =
                mock(InvitationTokenEncryptionService.class);
        ResendEmailAdapter adapter = mock(ResendEmailAdapter.class);
        InvitationEmailBuilder builder = new InvitationEmailBuilder(properties);
        return new Dependencies(
                properties,
                claimService,
                dataService,
                encryptionService,
                adapter,
                new InvitationEmailDeliveryWorker(
                        properties,
                        claimService,
                        dataService,
                        encryptionService,
                        builder,
                        adapter
                )
        );
    }

    private static void enqueueOneClaim(
            Dependencies dependencies,
            ClaimedInvitationEmailOutbox claim
    ) {
        when(dependencies.claimService().claimEligible(
                1,
                Duration.ofSeconds(dependencies.properties().getLeaseDurationSeconds())
        )).thenReturn(List.of(claim), List.of());
    }

    private static ClaimedInvitationEmailOutbox claim(int attempt) {
        return claim(attempt, 0);
    }

    private static ClaimedInvitationEmailOutbox claim(int attempt, int deliveryGeneration) {
        return new ClaimedInvitationEmailOutbox(
                UUID.fromString("b74a59c9-bcc7-46d4-b76d-6a5ea26b0001"),
                UUID.fromString("b74a59c9-bcc7-46d4-b76d-6a5ea26b0002"),
                attempt,
                Instant.parse("2026-12-10T00:02:00Z"),
                deliveryGeneration
        );
    }

    private static InvitationEmailDeliveryData deliveryData() {
        return new InvitationEmailDeliveryData(
                UUID.fromString("b74a59c9-bcc7-46d4-b76d-6a5ea26b0001"),
                UUID.fromString("b74a59c9-bcc7-46d4-b76d-6a5ea26b0002"),
                "member@example.com",
                Instant.parse("2026-12-16T12:00:00Z"),
                "test-key-v1",
                new byte[12],
                new byte[32]
        );
    }

    private record Dependencies(
            InvitationEmailProperties properties,
            InvitationEmailOutboxClaimService claimService,
            InvitationEmailDeliveryDataService deliveryDataService,
            InvitationTokenEncryptionService encryptionService,
            ResendEmailAdapter resendEmailAdapter,
            InvitationEmailDeliveryWorker worker
    ) {
    }
}

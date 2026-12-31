package com.teamos.membership.service;

import com.teamos.membership.config.InvitationEmailProperties;
import com.teamos.membership.email.InvitationEmailBuilder;
import com.teamos.membership.email.InvitationEmailDeliveryData;
import com.teamos.membership.email.InvitationEmailDeliveryDataService;
import com.teamos.membership.email.InvitationEmailDeliveryMode;
import com.teamos.membership.email.ResendDeliveryException;
import com.teamos.membership.email.ResendEmailAdapter;
import com.teamos.membership.email.ResendEmailRequest;
import com.teamos.membership.crypto.InvitationTokenEncryptionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

@Component
@ConditionalOnProperty(
        prefix = "teamos.invitations.email",
        name = "worker-enabled",
        havingValue = "true"
)
public class InvitationEmailDeliveryWorker {

    private static final Logger logger =
            LoggerFactory.getLogger(InvitationEmailDeliveryWorker.class);

    private final InvitationEmailProperties properties;
    private final InvitationEmailOutboxClaimService claimService;
    private final InvitationEmailDeliveryDataService deliveryDataService;
    private final InvitationTokenEncryptionService encryptionService;
    private final InvitationEmailBuilder emailBuilder;
    private final ResendEmailAdapter resendEmailAdapter;

    public InvitationEmailDeliveryWorker(
            InvitationEmailProperties properties,
            InvitationEmailOutboxClaimService claimService,
            InvitationEmailDeliveryDataService deliveryDataService,
            InvitationTokenEncryptionService encryptionService,
            InvitationEmailBuilder emailBuilder,
            ResendEmailAdapter resendEmailAdapter
    ) {
        this.properties = properties;
        this.claimService = claimService;
        this.deliveryDataService = deliveryDataService;
        this.encryptionService = encryptionService;
        this.emailBuilder = emailBuilder;
        this.resendEmailAdapter = resendEmailAdapter;
    }

    @Scheduled(fixedDelayString =
            "${teamos.invitations.email.worker-interval-millis:30000}")
    public void runScheduledBatch() {
        runBatch();
    }

    public synchronized void runBatch() {
        if (!properties.isWorkerEnabled()
                || properties.getMode() == InvitationEmailDeliveryMode.DISABLED) {
            return;
        }

        claimService.recoverExpiredLeases(
                properties.getBatchSize(),
                properties.getMaximumAttempts()
        );
        for (int processed = 0; processed < properties.getBatchSize(); processed++) {
            List<ClaimedInvitationEmailOutbox> claims = claimService.claimEligible(
                    1,
                    Duration.ofSeconds(properties.getLeaseDurationSeconds())
            );
            if (claims.isEmpty()) {
                return;
            }
            deliver(claims.getFirst());
        }
    }

    private void deliver(ClaimedInvitationEmailOutbox claim) {
        InvitationEmailDeliveryData data = deliveryDataService.loadForClaim(claim).orElse(null);
        if (data == null) {
            if (claimService.cancelIfCurrentClaim(claim)) {
                logger.warn("Cancelled invitation email claim {} because its invitation is unavailable",
                        claim.outboxId());
            } else {
                logger.warn("Skipping invitation email claim {} because it is no longer current",
                        claim.outboxId());
            }
            return;
        }

        String rawToken = encryptionService.decrypt(
                data.encryptionContext(),
                data.encryptionKeyId(),
                data.encryptionNonce(),
                data.tokenCiphertext()
        );
        String recipient = properties.getMode() == InvitationEmailDeliveryMode.RESEND_TEST
                ? properties.getApprovedTestRecipient()
                : data.recipientEmail();
        ResendEmailRequest email = emailBuilder.build(data, rawToken, recipient);

        String providerMessageId;
        try {
            providerMessageId = resendEmailAdapter.send(
                    email,
                    claim.outboxId(),
                    claim.deliveryGeneration()
            );
        } catch (ResendDeliveryException exception) {
            logger.warn(
                    "Invitation email delivery failed: outboxId={}, attempt={}, category={}, httpStatus={}, reason={}",
                    claim.outboxId(),
                    claim.attemptNumber(),
                    exception.getCategory(),
                    exception.getHttpStatus(),
                    exception.getMessage()
            );

            handleProviderFailure(claim, exception);
            return;
        }
        if (!claimService.markSent(claim, providerMessageId)) {
            logger.warn("Resend accepted invitation email, but claim {} is no longer current",
                    claim.outboxId());
        }
    }

    private void handleProviderFailure(
            ClaimedInvitationEmailOutbox claim,
            ResendDeliveryException exception
    ) {
        if (exception.getCategory() == ResendDeliveryException.Category.PERMANENT) {
            if (!claimService.markFailed(claim)) {
                logger.warn("Could not mark invitation email claim {} as failed because it is stale",
                        claim.outboxId());
            }
            return;
        }

        if (!claimService.markRetryableFailure(
                claim,
                retryDelay(claim.attemptNumber()),
                properties.getMaximumAttempts()
        )) {
            logger.warn("Could not retry invitation email claim {} because it is stale",
                    claim.outboxId());
        }
    }

    Duration retryDelay(int attemptNumber) {
        int exponent = Math.max(0, attemptNumber - 1);
        long multiplier = 1L << Math.min(exponent, 62);
        long initial = properties.getInitialRetryBackoffSeconds();
        long maximum = properties.getMaximumRetryBackoffSeconds();
        long delay = initial >= maximum / multiplier
                ? maximum
                : Math.min(maximum, initial * multiplier);
        return Duration.ofSeconds(delay);
    }
}

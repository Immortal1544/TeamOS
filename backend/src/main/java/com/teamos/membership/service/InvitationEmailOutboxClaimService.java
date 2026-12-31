package com.teamos.membership.service;

import com.teamos.membership.entity.InvitationEmailOutbox;
import com.teamos.membership.repository.InvitationEmailOutboxRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class InvitationEmailOutboxClaimService {

    static final int MIN_BATCH_SIZE = 1;
    static final int MAX_BATCH_SIZE = 100;
    static final Duration MIN_LEASE_DURATION = Duration.ofSeconds(10);
    static final Duration MAX_LEASE_DURATION = Duration.ofMinutes(30);
    static final Duration EXPIRED_LEASE_RETRY_DELAY = Duration.ofMinutes(1);
    static final Duration MAX_RETRY_DELAY = Duration.ofHours(6);

    private final InvitationEmailOutboxRepository outboxRepository;

    public InvitationEmailOutboxClaimService(InvitationEmailOutboxRepository outboxRepository) {
        this.outboxRepository = outboxRepository;
    }

    /**
     * Claims due QUEUED/RETRY rows with a short transaction and SKIP LOCKED. The
     * attempt number is incremented on each claim and acts as a fencing token for
     * completion, including after recovery from a crashed worker.
     */
    @Transactional
    public List<ClaimedInvitationEmailOutbox> claimEligible(int batchSize, Duration leaseDuration) {
        validateBatchSize(batchSize);
        validateLeaseDuration(leaseDuration);
        Instant now = databaseNow();
        Instant leaseExpiresAt = now.plus(leaseDuration);
        List<InvitationEmailOutbox> lockedRecords =
                outboxRepository.lockEligibleForClaim(now, batchSize);
        return lockedRecords.stream()
                .map(outbox -> {
                    Instant lease = outbox.claim(now, leaseExpiresAt);
                    return new ClaimedInvitationEmailOutbox(
                            outbox.getId(),
                            outbox.getInvitationId(),
                            outbox.getAttemptCount(),
                            lease,
                            outbox.getDeliveryGeneration()
                    );
                })
                .toList();
    }

    /**
     * Cancels expired claims whose invitations are no longer deliverable, and
     * returns valid claims to RETRY without resetting attempt history. A fixed
     * one-minute delay prevents a crash loop from becoming immediately eligible.
     */
    @Transactional
    public int recoverExpiredLeases(int batchSize) {
        return recoverExpiredLeases(batchSize, 8);
    }

    @Transactional
    public int recoverExpiredLeases(int batchSize, int maximumAttempts) {
        validateBatchSize(batchSize);
        if (maximumAttempts < 1 || maximumAttempts > 20) {
            throw new IllegalArgumentException("Maximum attempts are outside the allowed range");
        }
        Instant now = databaseNow();
        Instant retryAt = now.plus(EXPIRED_LEASE_RETRY_DELAY);
        List<InvitationEmailOutbox> expiredRecords =
                outboxRepository.lockExpiredLeases(now, batchSize);
        int recovered = 0;
        for (InvitationEmailOutbox outbox : expiredRecords) {
            if (!outboxRepository.hasDeliverableInvitation(outbox.getId())) {
                if (outbox.cancelDelivery()) {
                    recovered++;
                }
            } else if (outbox.recoverExpiredLease(now, retryAt, maximumAttempts)) {
                recovered++;
            }
        }
        return recovered;
    }

    @Transactional
    public boolean cancelIfCurrentClaim(ClaimedInvitationEmailOutbox claim) {
        Objects.requireNonNull(claim, "Claim must not be null");
        return outboxRepository.findByIdForUpdate(claim.outboxId())
                .map(outbox -> outbox.cancelIfCurrentClaim(
                        claim.attemptNumber(),
                        databaseNow()
                ))
                .orElse(false);
    }

    /**
     * Applies a successful worker completion only while its claim attempt and
     * lease are still current. The caller performs provider I/O outside this
     * transaction and supplies the immutable claim handle returned by claimEligible.
     */
    @Transactional
    public boolean markSent(ClaimedInvitationEmailOutbox claim, String providerMessageId) {
        Objects.requireNonNull(claim, "Claim must not be null");
        return outboxRepository.findByIdForUpdate(claim.outboxId())
                .map(outbox -> outbox.markSent(
                        claim.attemptNumber(),
                        databaseNow(),
                        providerMessageId
                ))
                .orElse(false);
    }

    /** Marks a current claim permanently failed; stale or expired claims are rejected. */
    @Transactional
    public boolean markFailed(ClaimedInvitationEmailOutbox claim) {
        Objects.requireNonNull(claim, "Claim must not be null");
        return outboxRepository.findByIdForUpdate(claim.outboxId())
                .map(outbox -> outbox.markFailed(claim.attemptNumber(), databaseNow()))
                .orElse(false);
    }

    @Transactional
    public boolean markRetryableFailure(
            ClaimedInvitationEmailOutbox claim,
            Duration retryDelay,
            int maximumAttempts
    ) {
        Objects.requireNonNull(claim, "Claim must not be null");
        Objects.requireNonNull(retryDelay, "Retry delay must not be null");
        if (retryDelay.isNegative() || retryDelay.isZero()
                || retryDelay.compareTo(MAX_RETRY_DELAY) > 0
                || maximumAttempts < MIN_BATCH_SIZE
                || maximumAttempts > 20) {
            throw new IllegalArgumentException("Retry policy is outside the allowed range");
        }
        return outboxRepository.findByIdForUpdate(claim.outboxId())
                .map(outbox -> {
                    Instant now = databaseNow();
                    return outbox.markRetryableFailure(
                            claim.attemptNumber(),
                            now,
                            now.plus(retryDelay),
                            maximumAttempts
                    );
                })
                .orElse(false);
    }

    private Instant databaseNow() {
        Long epochMillis = outboxRepository.currentDatabaseTimeEpochMillis();
        if (epochMillis == null) {
            throw new IllegalStateException("Database time is unavailable for outbox processing");
        }
        return Instant.ofEpochMilli(epochMillis);
    }

    static void validateBatchSize(int batchSize) {
        if (batchSize < MIN_BATCH_SIZE || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException("Outbox batch size is outside the allowed range");
        }
    }

    static void validateLeaseDuration(Duration leaseDuration) {
        if (leaseDuration == null
                || leaseDuration.compareTo(MIN_LEASE_DURATION) < 0
                || leaseDuration.compareTo(MAX_LEASE_DURATION) > 0) {
            throw new IllegalArgumentException("Outbox lease duration is outside the allowed range");
        }
    }
}

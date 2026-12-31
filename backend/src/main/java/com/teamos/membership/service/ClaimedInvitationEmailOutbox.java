package com.teamos.membership.service;

import java.time.Instant;
import java.util.UUID;

/** Immutable, non-sensitive handle for one claimed outbox attempt. */
public record ClaimedInvitationEmailOutbox(
        UUID outboxId,
        UUID invitationId,
        int attemptNumber,
        Instant leaseExpiresAt,
        int deliveryGeneration
) {

    public ClaimedInvitationEmailOutbox(
            UUID outboxId,
            UUID invitationId,
            int attemptNumber,
            Instant leaseExpiresAt
    ) {
        this(outboxId, invitationId, attemptNumber, leaseExpiresAt, 0);
    }
}

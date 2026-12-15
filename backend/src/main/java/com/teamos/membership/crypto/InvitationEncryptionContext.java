package com.teamos.membership.crypto;

import java.util.Objects;
import java.util.UUID;

public record InvitationEncryptionContext(UUID outboxId, UUID invitationId) {

    public InvitationEncryptionContext {
        Objects.requireNonNull(outboxId, "Outbox ID must not be null");
        Objects.requireNonNull(invitationId, "Invitation ID must not be null");
    }
}

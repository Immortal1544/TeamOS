package com.teamos.membership.service;

import com.teamos.membership.crypto.InvitationTokenEncryptionService;
import com.teamos.membership.entity.InvitationEmailOutboxStatus;
import com.teamos.membership.repository.InvitationEmailOutboxRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.Set;

@Service
@Transactional(readOnly = true)
public class InvitationEncryptionKeyRetirementService {

    private static final Set<InvitationEmailOutboxStatus> TOKEN_RETAINING_STATUSES =
            Set.copyOf(EnumSet.of(
                    InvitationEmailOutboxStatus.QUEUED,
                    InvitationEmailOutboxStatus.PROCESSING,
                    InvitationEmailOutboxStatus.RETRY,
                    InvitationEmailOutboxStatus.FAILED
            ));

    private final InvitationEmailOutboxRepository outboxRepository;
    private final InvitationTokenEncryptionService encryptionService;

    public InvitationEncryptionKeyRetirementService(
            InvitationEmailOutboxRepository outboxRepository,
            InvitationTokenEncryptionService encryptionService
    ) {
        this.outboxRepository = outboxRepository;
        this.encryptionService = encryptionService;
    }

    /**
     * Throws unless {@code keyId} is a configured, non-active key with no outbox
     * token material referencing it. This is a point-in-time safeguard, not a
     * distributed retirement lock. Operationally, rotate every writer to a new
     * active key and ensure no old application instance can enqueue with this key;
     * then pause or drain delivery workers and in-flight cleanup/decryption before
     * checking. Only after the check succeeds should the previous key be removed
     * from configuration and the application instances be restarted. A future
     * worker must not create new records using a previous key.
     */
    public void assertSafeToRetire(String keyId) {
        encryptionService.validateConfiguredPreviousKey(keyId);
        if (outboxRepository.existsByEncryptionKeyIdAndStatusInAndTokenCiphertextIsNotNull(
                keyId,
                TOKEN_RETAINING_STATUSES
        )) {
            throw new IllegalStateException("Invitation encryption key is still required by outbox records");
        }
    }
}

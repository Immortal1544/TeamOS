package com.teamos.membership.service;

import com.teamos.auth.repository.EmailVerificationRepository;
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
    private final EmailVerificationRepository emailVerificationRepository;
    private final InvitationTokenEncryptionService encryptionService;

    public InvitationEncryptionKeyRetirementService(
            InvitationEmailOutboxRepository outboxRepository,
            EmailVerificationRepository emailVerificationRepository,
            InvitationTokenEncryptionService encryptionService
    ) {
        this.outboxRepository = outboxRepository;
        this.emailVerificationRepository = emailVerificationRepository;
        this.encryptionService = encryptionService;
    }

    /**
     * Throws unless {@code keyId} is a configured, non-active key with no token material
     * referencing it in the invitation email outbox or in email verifications. Both are
     * encrypted with the one shared invitation key ring; a separate ring for either would
     * make this check wrong.
     *
     * <p>This is a point-in-time read without locks, not a distributed retirement lock. It
     * cannot stop an instance that still uses the old key from writing with it just after
     * the check. Operationally:
     * <ol>
     * <li>Switch every instance's writers to a new active key, or stop the instance.</li>
     * <li>Pause or drain delivery workers and in-flight cleanup and decryption.</li>
     * <li>Run this check.</li>
     * <li>Only if it passes, remove the previous key from configuration and restart.</li>
     * </ol>
     * Nothing may create new records using a previous key.
     */
    public void assertSafeToRetire(String keyId) {
        encryptionService.validateConfiguredPreviousKey(keyId);
        if (outboxRepository.existsByEncryptionKeyIdAndStatusInAndTokenCiphertextIsNotNull(
                keyId,
                TOKEN_RETAINING_STATUSES
        ) || emailVerificationRepository.existsByEncryptionKeyIdAndTokenCiphertextIsNotNull(keyId)) {
            throw new IllegalStateException(
                    "Invitation encryption key is still required by stored token records");
        }
    }
}

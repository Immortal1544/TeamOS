package com.teamos.auth.service;

import com.teamos.auth.config.EmailVerificationProperties;
import com.teamos.auth.crypto.EmailVerificationTokenEncryptionService;
import com.teamos.auth.entity.EmailVerification;
import com.teamos.auth.entity.EmailVerificationIssueReason;
import com.teamos.auth.repository.EmailVerificationRepository;
import com.teamos.common.crypto.AesGcmKeyRing;
import com.teamos.user.entity.User;
import com.teamos.user.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class EmailVerificationIssuanceService {

    private static final Duration TOKEN_LIFETIME = Duration.ofHours(24);

    private final EmailVerificationProperties properties;
    private final UserRepository userRepository;
    private final EmailVerificationRepository verificationRepository;
    private final EmailVerificationTokenService tokenService;
    private final EmailVerificationTokenEncryptionService encryptionService;

    public EmailVerificationIssuanceService(
            EmailVerificationProperties properties,
            UserRepository userRepository,
            EmailVerificationRepository verificationRepository,
            EmailVerificationTokenService tokenService,
            EmailVerificationTokenEncryptionService encryptionService
    ) {
        this.properties = properties;
        this.userRepository = userRepository;
        this.verificationRepository = verificationRepository;
        this.tokenService = tokenService;
        this.encryptionService = encryptionService;
    }

    /**
     * Queues a new token for an unverified user, invalidating any live one. Returns the new
     * record's ID, or empty when issuance is disabled or the user is already verified.
     *
     * <p>Joins the caller's transaction so that the token commits or rolls back with it. The
     * user row is locked before any verification row; every path that touches both must keep
     * that order.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> issue(User user, EmailVerificationIssueReason reason) {
        Objects.requireNonNull(user, "User must not be null");
        Objects.requireNonNull(reason, "Issue reason must not be null");
        if (!properties.isEnabled()) {
            return Optional.empty();
        }

        UUID userId = user.getId();
        boolean unverified = userRepository.lockAndCheckUnverified(userId)
                .orElseThrow(() -> new IllegalStateException("User is unavailable"));
        if (!unverified) {
            return Optional.empty();
        }

        // Read after the lock, so that time spent waiting does not shorten the lifetime.
        Instant now = Instant.ofEpochMilli(verificationRepository.currentDatabaseTimeEpochMillis());
        // A bulk update, so the old row is closed before the new one is inserted.
        verificationRepository.invalidateLiveByUserId(userId, now);

        UUID verificationId = UUID.randomUUID();
        EmailVerificationTokenService.GeneratedToken token = tokenService.generate();
        AesGcmKeyRing.Sealed encryptedToken =
                encryptionService.encrypt(verificationId, userId, token.rawToken());
        EmailVerification saved = verificationRepository.saveAndFlush(EmailVerification.queued(
                verificationId,
                user,
                reason,
                token.tokenHash(),
                encryptedToken,
                now,
                now.plus(TOKEN_LIFETIME)
        ));
        return Optional.of(saved.getId());
    }
}

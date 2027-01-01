package com.teamos.auth.repository;

import com.teamos.auth.entity.EmailVerification;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface EmailVerificationRepository extends Repository<EmailVerification, UUID> {

    /** Returns the managed instance, which is the one that receives database-generated values. */
    EmailVerification save(EmailVerification verification);

    EmailVerification saveAndFlush(EmailVerification verification);

    Optional<EmailVerification> findById(UUID id);

    Optional<EmailVerification> findByTokenHash(String tokenHash);

    /** The user's unclosed row, which may already have expired. */
    @Query("""
            select verification
            from EmailVerification verification
            where verification.user.id = :userId
              and verification.consumedAt is null
              and verification.invalidatedAt is null
            """)
    Optional<EmailVerification> findLiveByUserId(@Param("userId") UUID userId);

    boolean existsByEncryptionKeyIdAndTokenCiphertextIsNotNull(String encryptionKeyId);

    /** Rounded down, so that it never runs ahead of a later {@code clock_timestamp()}. */
    @Query(
            value = "SELECT FLOOR(EXTRACT(EPOCH FROM clock_timestamp()) * 1000)::BIGINT",
            nativeQuery = true
    )
    Long currentDatabaseTimeEpochMillis();

    /**
     * Closes the user's live row, if any. Undelivered rows become CANCELLED, while SENT and
     * FAILED rows keep their status. Token material and the lease are always cleared.
     *
     * <p>This bypasses the persistence context: already loaded instances are not refreshed.
     */
    @Modifying(flushAutomatically = true)
    @Query("""
            update EmailVerification verification
            set verification.invalidatedAt = :closedAt,
                verification.status = case
                    when verification.status in (
                        com.teamos.auth.entity.EmailVerificationStatus.QUEUED,
                        com.teamos.auth.entity.EmailVerificationStatus.PROCESSING,
                        com.teamos.auth.entity.EmailVerificationStatus.RETRY
                    ) then com.teamos.auth.entity.EmailVerificationStatus.CANCELLED
                    else verification.status
                end,
                verification.tokenCiphertext = null,
                verification.encryptionNonce = null,
                verification.encryptionKeyId = null,
                verification.leaseExpiresAt = null,
                verification.updatedAt = :closedAt
            where verification.user.id = :userId
              and verification.consumedAt is null
              and verification.invalidatedAt is null
            """)
    int invalidateLiveByUserId(
            @Param("userId") UUID userId,
            @Param("closedAt") Instant closedAt
    );
}

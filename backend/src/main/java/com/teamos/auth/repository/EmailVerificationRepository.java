package com.teamos.auth.repository;

import com.teamos.auth.entity.EmailVerification;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface EmailVerificationRepository extends Repository<EmailVerification, UUID> {

    /** Returns the managed instance, which is the one that receives database-generated values. */
    EmailVerification save(EmailVerification verification);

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
}

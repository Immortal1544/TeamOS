package com.teamos.user.repository;

import com.teamos.user.entity.EmailVerificationSource;
import com.teamos.user.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);

    @Query("""
            select u.id as id, u.email as email, u.passwordHash as passwordHash
            from User u
            where lower(u.email) = lower(:email)
            """)
    Optional<UserCredentialProjection> findCredentialsByEmail(@Param("email") String email);

    @Query("""
            select u.id as id, u.email as email, u.passwordHash as passwordHash
            from User u
            where u.id = :userId
            """)
    Optional<UserCredentialProjection> findCredentialsById(@Param("userId") UUID userId);

    /** Returns 0 when the user is already verified, leaving the original metadata in place. */
    @Modifying(flushAutomatically = true)
    @Query("""
            update User u
            set u.emailVerifiedAt = :verifiedAt,
                u.emailVerificationSource = :source,
                u.updatedAt = :updatedAt
            where u.id = :userId and u.emailVerifiedAt is null
            """)
    int markEmailVerifiedIfUnverified(
            @Param("userId") UUID userId,
            @Param("verifiedAt") Instant verifiedAt,
            @Param("source") EmailVerificationSource source,
            @Param("updatedAt") Instant updatedAt
    );
}

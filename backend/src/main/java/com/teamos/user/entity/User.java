package com.teamos.user.entity;

import com.teamos.common.entity.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "users")
public class User extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "email", nullable = false, length = 320)
    private String email;

    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    // Read-only for JPA so that an entity flush can never set or erase verification state.
    // The only writer is UserRepository.markEmailVerifiedIfUnverified.
    @Column(name = "email_verified_at", insertable = false, updatable = false)
    private Instant emailVerifiedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "email_verification_source", length = 20, insertable = false, updatable = false)
    private EmailVerificationSource emailVerificationSource;

    protected User() {
    }

    public static User createForRegistration(String email, String passwordHash) {
        User user = new User();
        user.email = Objects.requireNonNull(email, "Email must not be null");
        user.passwordHash = Objects.requireNonNull(passwordHash, "Password hash must not be null");
        return user;
    }

    public UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public Instant getEmailVerifiedAt() {
        return emailVerifiedAt;
    }

    public EmailVerificationSource getEmailVerificationSource() {
        return emailVerificationSource;
    }

    public void changePasswordHash(String passwordHash) {
        this.passwordHash = Objects.requireNonNull(passwordHash, "Password hash must not be null");
    }

}

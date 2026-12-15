package com.teamos.membership.entity;

import com.teamos.common.entity.AuditableEntity;
import com.teamos.organization.entity.Organization;
import com.teamos.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "organization_invitations")
public class OrganizationInvitation extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false, updatable = false)
    private Organization organization;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invited_by_user_id", nullable = false, updatable = false)
    private User invitedBy;

    @Column(name = "email_normalized", nullable = false, length = 320, updatable = false)
    private String emailNormalized;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20, updatable = false)
    private MembershipRole role;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private OrganizationInvitationStatus status;

    @Column(name = "token_hash", nullable = false, length = 64, unique = true, updatable = false)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected OrganizationInvitation() {
    }

    public static OrganizationInvitation create(
            Organization organization,
            User invitedBy,
            String emailNormalized,
            String tokenHash,
            Instant expiresAt
    ) {
        OrganizationInvitation invitation = new OrganizationInvitation();
        invitation.organization = Objects.requireNonNull(
                organization,
                "Organization must not be null"
        );
        invitation.invitedBy = Objects.requireNonNull(invitedBy, "Inviter must not be null");
        invitation.emailNormalized = requireText(emailNormalized, "Normalized email");
        if (emailNormalized.length() > 320) {
            throw new IllegalArgumentException("Normalized email must be at most 320 characters");
        }
        if (!emailNormalized.equals(emailNormalized.strip())
                || !emailNormalized.equals(emailNormalized.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("Email must be normalized");
        }
        invitation.role = MembershipRole.MEMBER;
        invitation.status = OrganizationInvitationStatus.PENDING;
        invitation.tokenHash = requireText(tokenHash, "Token hash");
        if (!tokenHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Token hash must be a SHA-256 hexadecimal value");
        }
        invitation.expiresAt = Objects.requireNonNull(expiresAt, "Expiry must not be null");
        return invitation;
    }

    public void accept(Instant acceptedAt) {
        requirePending();
        Instant timestamp = Objects.requireNonNull(acceptedAt, "Acceptance time must not be null");
        if (!timestamp.isBefore(expiresAt)) {
            throw new IllegalStateException("Expired invitation cannot be accepted");
        }
        this.status = OrganizationInvitationStatus.ACCEPTED;
        this.acceptedAt = timestamp;
    }

    public void revoke(Instant revokedAt) {
        requirePending();
        Instant timestamp = Objects.requireNonNull(
                revokedAt,
                "Revocation time must not be null"
        );
        this.status = OrganizationInvitationStatus.REVOKED;
        this.revokedAt = timestamp;
    }

    public void expire(Instant expiredAt) {
        requirePending();
        Instant timestamp = Objects.requireNonNull(expiredAt, "Expiration time must not be null");
        if (timestamp.isBefore(expiresAt)) {
            throw new IllegalStateException("Invitation cannot expire before its expiry time");
        }
        this.status = OrganizationInvitationStatus.EXPIRED;
    }

    private void requirePending() {
        if (status != OrganizationInvitationStatus.PENDING) {
            throw new IllegalStateException("Only pending invitations can change state");
        }
    }

    private static String requireText(String value, String label) {
        Objects.requireNonNull(value, label + " must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException(label + " must not be blank");
        }
        return value;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrganizationId() {
        return organization.getId();
    }

    public UUID getInvitedByUserId() {
        return invitedBy.getId();
    }

    public String getEmailNormalized() {
        return emailNormalized;
    }

    public MembershipRole getRole() {
        return role;
    }

    public OrganizationInvitationStatus getStatus() {
        return status;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getAcceptedAt() {
        return acceptedAt;
    }

    public Instant getRevokedAt() {
        return revokedAt;
    }
}

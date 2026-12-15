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

import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "memberships")
public class Membership extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false)
    private Organization organization;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20)
    private MembershipRole role;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private MembershipStatus status;

    protected Membership() {
    }

    public static Membership createOwner(User user, Organization organization) {
        Membership membership = new Membership();
        membership.user = Objects.requireNonNull(user, "User must not be null");
        membership.organization = Objects.requireNonNull(
                organization,
                "Organization must not be null"
        );
        membership.role = MembershipRole.OWNER;
        membership.status = MembershipStatus.ACTIVE;
        return membership;
    }

    public static Membership createMember(User user, Organization organization) {
        Membership membership = new Membership();
        membership.user = Objects.requireNonNull(user, "User must not be null");
        membership.organization = Objects.requireNonNull(
                organization,
                "Organization must not be null"
        );
        membership.role = MembershipRole.MEMBER;
        membership.status = MembershipStatus.ACTIVE;
        return membership;
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public Organization getOrganization() {
        return organization;
    }

    public MembershipRole getRole() {
        return role;
    }

    public MembershipStatus getStatus() {
        return status;
    }

    public void changeRole(MembershipRole role) {
        this.role = Objects.requireNonNull(role, "Membership role must not be null");
    }

}

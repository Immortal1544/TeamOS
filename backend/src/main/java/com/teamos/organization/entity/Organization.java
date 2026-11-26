package com.teamos.organization.entity;

import com.teamos.common.entity.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "organizations")
public class Organization extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "slug", nullable = false, length = 150)
    private String slug;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private OrganizationStatus status;

    protected Organization() {
    }

    public static Organization createActive(String name, String slug) {
        Organization organization = new Organization();
        organization.name = Objects.requireNonNull(name, "Organization name must not be null");
        organization.slug = Objects.requireNonNull(slug, "Organization slug must not be null");
        organization.status = OrganizationStatus.ACTIVE;
        return organization;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getSlug() {
        return slug;
    }

    public OrganizationStatus getStatus() {
        return status;
    }

    public void rename(String name) {
        this.name = Objects.requireNonNull(name, "Organization name must not be null");
    }

}

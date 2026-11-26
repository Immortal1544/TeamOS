package com.teamos.workspace.entity;

import com.teamos.common.entity.AuditableEntity;
import com.teamos.organization.entity.Organization;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
@Table(name = "workspaces")
public class Workspace extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false)
    private Organization organization;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    protected Workspace() {
    }

    public static Workspace create(Organization organization, String name) {
        Workspace workspace = new Workspace();
        workspace.organization = Objects.requireNonNull(
                organization,
                "Organization must not be null"
        );
        workspace.name = Objects.requireNonNull(name, "Workspace name must not be null");
        return workspace;
    }

    public UUID getId() {
        return id;
    }

    public Organization getOrganization() {
        return organization;
    }

    public String getName() {
        return name;
    }

    public void rename(String name) {
        this.name = name;
    }

}

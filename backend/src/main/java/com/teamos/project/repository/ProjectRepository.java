package com.teamos.project.repository;

import com.teamos.project.entity.Project;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProjectRepository extends JpaRepository<Project, UUID> {

    Optional<Project> findByIdAndWorkspaceOrganizationId(UUID id, UUID organizationId);

    Optional<Project> findByIdAndWorkspaceIdAndWorkspaceOrganizationId(
            UUID id,
            UUID workspaceId,
            UUID organizationId
    );

    List<Project> findAllByWorkspaceIdAndWorkspaceOrganizationId(
            UUID workspaceId,
            UUID organizationId
    );
}

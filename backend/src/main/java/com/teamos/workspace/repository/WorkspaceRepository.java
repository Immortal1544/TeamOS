package com.teamos.workspace.repository;

import com.teamos.workspace.entity.Workspace;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WorkspaceRepository extends JpaRepository<Workspace, UUID> {

    Optional<Workspace> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<Workspace> findAllByOrganizationId(UUID organizationId);
}

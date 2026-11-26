package com.teamos.task.repository;

import com.teamos.task.entity.Task;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TaskRepository extends JpaRepository<Task, UUID> {

    Optional<Task> findByIdAndProjectIdAndProjectWorkspaceOrganizationId(
            UUID id,
            UUID projectId,
            UUID organizationId
    );

    @EntityGraph(attributePaths = "assignee")
    Optional<Task> findByIdAndProjectIdAndProjectWorkspaceIdAndProjectWorkspaceOrganizationId(
            UUID id,
            UUID projectId,
            UUID workspaceId,
            UUID organizationId
    );

    List<Task> findAllByProjectIdAndProjectWorkspaceOrganizationId(
            UUID projectId,
            UUID organizationId
    );

    @EntityGraph(attributePaths = "assignee")
    List<Task> findAllByProjectIdAndProjectWorkspaceIdAndProjectWorkspaceOrganizationIdOrderByPositionAscIdAsc(
            UUID projectId,
            UUID workspaceId,
            UUID organizationId
    );
}

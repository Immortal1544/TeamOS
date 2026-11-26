package com.teamos.project.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.membership.service.OrganizationPermission;
import com.teamos.project.entity.Project;
import com.teamos.project.repository.ProjectRepository;
import com.teamos.workspace.entity.Workspace;
import com.teamos.workspace.repository.WorkspaceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;

@Service
@Validated
public class ProjectService {

    private final ProjectRepository projectRepository;
    private final WorkspaceRepository workspaceRepository;
    private final MembershipAuthorizationService authorizationService;

    public ProjectService(
            ProjectRepository projectRepository,
            WorkspaceRepository workspaceRepository,
            MembershipAuthorizationService authorizationService
    ) {
        this.projectRepository = projectRepository;
        this.workspaceRepository = workspaceRepository;
        this.authorizationService = authorizationService;
    }

    @Transactional(readOnly = true)
    public List<Project> findAllByWorkspaceId(UUID organizationId, UUID workspaceId) {
        authorizationService.requirePermission(organizationId, OrganizationPermission.READ_RESOURCES);
        requireWorkspace(organizationId, workspaceId);
        return projectRepository.findAllByWorkspaceIdAndWorkspaceOrganizationId(
                workspaceId,
                organizationId
        );
    }

    @Transactional(readOnly = true)
    public Project findById(UUID organizationId, UUID workspaceId, UUID projectId) {
        authorizationService.requirePermission(organizationId, OrganizationPermission.READ_RESOURCES);
        requireWorkspace(organizationId, workspaceId);
        return findScopedProject(organizationId, workspaceId, projectId);
    }

    @Transactional
    public Project create(
            UUID organizationId,
            UUID workspaceId,
            @NotBlank @Size(max = 150) String name,
            @Size(max = ProjectUpdateCommand.MAX_DESCRIPTION_LENGTH) String description
    ) {
        authorizationService.requirePermission(organizationId, OrganizationPermission.MANAGE_RESOURCES);
        Workspace workspace = requireWorkspace(organizationId, workspaceId);
        return projectRepository.saveAndFlush(
                Project.create(workspace, normalizeName(name), description)
        );
    }

    @Transactional
    public Project updateDetails(
            UUID organizationId,
            UUID workspaceId,
            UUID projectId,
            @Valid ProjectUpdateCommand update
    ) {
        authorizationService.requirePermission(organizationId, OrganizationPermission.READ_RESOURCES);
        requireWorkspace(organizationId, workspaceId);
        Project project = findScopedProject(organizationId, workspaceId, projectId);
        authorizationService.requirePermission(organizationId, OrganizationPermission.MANAGE_RESOURCES);
        if (update.nameProvided()) {
            project.rename(normalizeName(update.name()));
        }
        if (update.descriptionProvided()) {
            project.updateDescription(update.description());
        }
        return project;
    }

    private Workspace requireWorkspace(UUID organizationId, UUID workspaceId) {
        return workspaceRepository.findByIdAndOrganizationId(workspaceId, organizationId)
                .orElseThrow(TenantResourceNotFoundException::new);
    }

    private Project findScopedProject(UUID organizationId, UUID workspaceId, UUID projectId) {
        return projectRepository.findByIdAndWorkspaceIdAndWorkspaceOrganizationId(
                        projectId,
                        workspaceId,
                        organizationId
                )
                .orElseThrow(TenantResourceNotFoundException::new);
    }

    private static String normalizeName(String name) {
        String normalizedName = name.strip();
        if (normalizedName.isEmpty() || normalizedName.length() > 150) {
            throw new IllegalArgumentException(
                    "Project name must contain between 1 and 150 characters"
            );
        }
        return normalizedName;
    }
}

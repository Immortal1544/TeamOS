package com.teamos.workspace.service;

import com.teamos.activity.entity.ActivityEventType;
import com.teamos.activity.entity.ActivityMetadata;
import com.teamos.activity.entity.ActivityResourceType;
import com.teamos.activity.service.ActivityService;
import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.membership.service.OrganizationPermission;
import com.teamos.membership.entity.Membership;
import com.teamos.workspace.entity.Workspace;
import com.teamos.workspace.repository.WorkspaceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@Validated
public class WorkspaceService {

    private final WorkspaceRepository workspaceRepository;
    private final MembershipAuthorizationService authorizationService;
    private final ActivityService activityService;

    public WorkspaceService(
            WorkspaceRepository workspaceRepository,
            MembershipAuthorizationService authorizationService,
            ActivityService activityService
    ) {
        this.workspaceRepository = workspaceRepository;
        this.authorizationService = authorizationService;
        this.activityService = activityService;
    }

    @Transactional(readOnly = true)
    public List<Workspace> findAllByOrganizationId(UUID organizationId) {
        authorizationService.requirePermission(organizationId, OrganizationPermission.READ_RESOURCES);
        return workspaceRepository.findAllByOrganizationId(organizationId);
    }

    @Transactional(readOnly = true)
    public Workspace findById(UUID organizationId, UUID workspaceId) {
        authorizationService.requirePermission(organizationId, OrganizationPermission.READ_RESOURCES);
        return findScopedWorkspace(organizationId, workspaceId);
    }

    @Transactional
    public Workspace create(
            UUID organizationId,
            @NotBlank @Size(max = 150) String name
    ) {
        Membership membership = authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.MANAGE_RESOURCES
        );
        return workspaceRepository.saveAndFlush(
                Workspace.create(membership.getOrganization(), normalizeName(name))
        );
    }

    @Transactional
    public Workspace rename(
            UUID organizationId,
            UUID workspaceId,
            @NotBlank @Size(max = 150) String name
    ) {
        authorizationService.requirePermission(organizationId, OrganizationPermission.READ_RESOURCES);
        Workspace workspace = findScopedWorkspace(organizationId, workspaceId);
        authorizationService.requirePermission(organizationId, OrganizationPermission.MANAGE_RESOURCES);
        String oldName = workspace.getName();
        String newName = normalizeName(name);
        if (!Objects.equals(oldName, newName)) {
            workspace.rename(newName);
            activityService.recordEvent(
                    organizationId,
                    ActivityEventType.WORKSPACE_RENAMED,
                    ActivityResourceType.WORKSPACE,
                    workspace.getId(),
                    ActivityMetadata.changedFields(List.of("name"))
            );
        }
        return workspace;
    }

    private static String normalizeName(String name) {
        String normalizedName = name.strip();
        if (normalizedName.isEmpty() || normalizedName.length() > 150) {
            throw new IllegalArgumentException(
                    "Workspace name must contain between 1 and 150 characters"
            );
        }
        return normalizedName;
    }

    private Workspace findScopedWorkspace(UUID organizationId, UUID workspaceId) {
        return workspaceRepository.findByIdAndOrganizationId(workspaceId, organizationId)
                .orElseThrow(TenantResourceNotFoundException::new);
    }
}

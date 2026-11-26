package com.teamos.project.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.membership.service.OrganizationPermission;
import com.teamos.project.entity.Project;
import com.teamos.project.repository.ProjectRepository;
import com.teamos.workspace.entity.Workspace;
import com.teamos.workspace.repository.WorkspaceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProjectServiceTest {

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private MembershipAuthorizationService authorizationService;

    @InjectMocks
    private ProjectService projectService;

    @Test
    void createScopesWorkspaceRequiresManagementAndTrimsName() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        Workspace workspace = org.mockito.Mockito.mock(Workspace.class);
        when(workspaceRepository.findByIdAndOrganizationId(workspaceId, organizationId))
                .thenReturn(Optional.of(workspace));

        Project savedProject = org.mockito.Mockito.mock(Project.class);
        when(projectRepository.saveAndFlush(any(Project.class))).thenReturn(savedProject);

        Project result = projectService.create(
                organizationId,
                workspaceId,
                "  Roadmap  ",
                "  Initial plan  "
        );

        ArgumentCaptor<Project> projectCaptor = ArgumentCaptor.forClass(Project.class);
        verify(projectRepository).saveAndFlush(projectCaptor.capture());
        Project createdProject = projectCaptor.getValue();
        assertEquals(workspace, createdProject.getWorkspace());
        assertEquals("Roadmap", createdProject.getName());
        assertEquals("  Initial plan  ", createdProject.getDescription());
        assertEquals(savedProject, result);
        verify(authorizationService).requirePermission(
                organizationId,
                OrganizationPermission.MANAGE_RESOURCES
        );
    }

    @Test
    void createDoesNotPersistWhenManagementIsDenied() {
        UUID organizationId = UUID.randomUUID();
        org.mockito.Mockito.doThrow(new AccessDeniedException("Access denied"))
                .when(authorizationService)
                .requirePermission(organizationId, OrganizationPermission.MANAGE_RESOURCES);

        assertThrows(AccessDeniedException.class, () -> projectService.create(
                organizationId,
                UUID.randomUUID(),
                "Roadmap",
                null
        ));

        verify(workspaceRepository, never()).findByIdAndOrganizationId(any(), any());
        verify(projectRepository, never()).saveAndFlush(any(Project.class));
    }

    @Test
    void updateRequiresWorkspaceAndProjectToBelongToOrganizationAndParent() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        when(workspaceRepository.findByIdAndOrganizationId(workspaceId, organizationId))
                .thenReturn(Optional.empty());

        assertThrows(TenantResourceNotFoundException.class, () ->
                projectService.updateDetails(
                        organizationId,
                        workspaceId,
                        projectId,
                        new ProjectUpdateCommand(true, "Updated", false, null)
                )
        );

        verify(projectRepository, never())
                .findByIdAndWorkspaceIdAndWorkspaceOrganizationId(any(), any(), any());
    }

    @Test
    void updateChangesOnlyProvidedFieldsAfterScopedLookupsAndManagementAuthorization() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        Workspace workspace = org.mockito.Mockito.mock(Workspace.class);
        Project project = org.mockito.Mockito.mock(Project.class);
        when(workspaceRepository.findByIdAndOrganizationId(workspaceId, organizationId))
                .thenReturn(Optional.of(workspace));
        when(projectRepository.findByIdAndWorkspaceIdAndWorkspaceOrganizationId(
                projectId,
                workspaceId,
                organizationId
        )).thenReturn(Optional.of(project));

        assertEquals(project, projectService.updateDetails(
                organizationId,
                workspaceId,
                projectId,
                new ProjectUpdateCommand(true, "  Updated  ", false, null)
        ));

        verify(authorizationService).requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        );
        verify(authorizationService).requirePermission(
                organizationId,
                OrganizationPermission.MANAGE_RESOURCES
        );
        verify(project).rename("Updated");
        verify(project, never()).updateDescription(any());
        verify(projectRepository).findByIdAndWorkspaceIdAndWorkspaceOrganizationId(
                projectId,
                workspaceId,
                organizationId
        );
    }

    @Test
    void memberCannotUpdateProject() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        Workspace workspace = org.mockito.Mockito.mock(Workspace.class);
        Project project = org.mockito.Mockito.mock(Project.class);
        when(workspaceRepository.findByIdAndOrganizationId(workspaceId, organizationId))
                .thenReturn(Optional.of(workspace));
        when(projectRepository.findByIdAndWorkspaceIdAndWorkspaceOrganizationId(
                projectId,
                workspaceId,
                organizationId
        )).thenReturn(Optional.of(project));
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        )).thenReturn(org.mockito.Mockito.mock(com.teamos.membership.entity.Membership.class));
        org.mockito.Mockito.doThrow(new AccessDeniedException("Access denied"))
                .when(authorizationService)
                .requirePermission(organizationId, OrganizationPermission.MANAGE_RESOURCES);

        assertThrows(AccessDeniedException.class, () -> projectService.updateDetails(
                organizationId,
                workspaceId,
                projectId,
                new ProjectUpdateCommand(true, "Forbidden", false, null)
        ));

        verify(project, never()).rename(any());
        verify(project, never()).updateDescription(any());
    }
}

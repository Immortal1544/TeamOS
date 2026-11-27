package com.teamos.project.service;

import com.teamos.activity.entity.ActivityEventType;
import com.teamos.activity.entity.ActivityMetadata;
import com.teamos.activity.entity.ActivityResourceType;
import com.teamos.activity.service.ActivityService;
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
import static org.mockito.Mockito.verifyNoInteractions;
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

    @Mock
    private ActivityService activityService;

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
        UUID projectId = UUID.randomUUID();
        when(savedProject.getId()).thenReturn(projectId);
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
        verify(activityService).recordEvent(
                organizationId,
                ActivityEventType.PROJECT_CREATED,
                ActivityResourceType.PROJECT,
                projectId,
                null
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
        verifyNoInteractions(activityService);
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
        verifyNoInteractions(activityService);
    }

    @Test
    void updateChangesOnlyProvidedFieldsAfterScopedLookupsAndManagementAuthorization() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        Project project = stubUpdateTarget(
                organizationId,
                workspaceId,
                projectId,
                "Existing",
                "Existing description"
        );
        when(project.getId()).thenReturn(projectId);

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
        verifyUpdatedEvent(organizationId, projectId, "name");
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
        verifyNoInteractions(activityService);
    }

    @Test
    void updateRecordsChangedDescriptionIncludingExplicitNull() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        Project project = stubUpdateTarget(
                organizationId,
                workspaceId,
                projectId,
                "Existing",
                "Existing description"
        );
        when(project.getId()).thenReturn(projectId);

        projectService.updateDetails(
                organizationId,
                workspaceId,
                projectId,
                new ProjectUpdateCommand(false, null, true, null)
        );

        verify(project).updateDescription(null);
        verify(project, never()).rename(any());
        verifyUpdatedEvent(organizationId, projectId, "description");
    }

    @Test
    void updateRecordsChangedDescription() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        Project project = stubUpdateTarget(
                organizationId,
                workspaceId,
                projectId,
                "Existing",
                "Original description"
        );
        when(project.getId()).thenReturn(projectId);

        projectService.updateDetails(
                organizationId,
                workspaceId,
                projectId,
                new ProjectUpdateCommand(false, null, true, "Revised description")
        );

        verify(project).updateDescription("Revised description");
        verify(project, never()).rename(any());
        verifyUpdatedEvent(organizationId, projectId, "description");
    }

    @Test
    void updateRecordsBothChangedFields() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        Project project = stubUpdateTarget(
                organizationId,
                workspaceId,
                projectId,
                "Existing",
                "Existing description"
        );
        when(project.getId()).thenReturn(projectId);

        projectService.updateDetails(
                organizationId,
                workspaceId,
                projectId,
                new ProjectUpdateCommand(true, "Updated", true, "Updated description")
        );

        verify(project).rename("Updated");
        verify(project).updateDescription("Updated description");
        verifyUpdatedEvent(organizationId, projectId, "name", "description");
    }

    @Test
    void unchangedSuppliedValueDoesNotRecordAnEvent() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        Project project = stubUpdateTarget(
                organizationId,
                workspaceId,
                projectId,
                "Existing",
                "Existing description"
        );

        projectService.updateDetails(
                organizationId,
                workspaceId,
                projectId,
                new ProjectUpdateCommand(true, "  Existing  ", false, null)
        );

        verify(project, never()).rename(any());
        verify(project, never()).updateDescription(any());
        verifyNoInteractions(activityService);
    }

    @Test
    void noOpUpdateWithAllCurrentValuesDoesNotRecordAnEvent() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        Project project = stubUpdateTarget(
                organizationId,
                workspaceId,
                projectId,
                "Existing",
                "Existing description"
        );

        projectService.updateDetails(
                organizationId,
                workspaceId,
                projectId,
                new ProjectUpdateCommand(
                        true,
                        "Existing",
                        true,
                        "Existing description"
                )
        );

        verify(project, never()).rename(any());
        verify(project, never()).updateDescription(any());
        verifyNoInteractions(activityService);
    }

    @Test
    void changedFieldMetadataExcludesMissingPatchFields() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        Project project = stubUpdateTarget(
                organizationId,
                workspaceId,
                projectId,
                "Existing",
                "Existing description"
        );
        when(project.getId()).thenReturn(projectId);

        projectService.updateDetails(
                organizationId,
                workspaceId,
                projectId,
                new ProjectUpdateCommand(true, "Updated", false, null)
        );

        verify(project).rename("Updated");
        verify(project, never()).updateDescription(any());
        verifyUpdatedEvent(organizationId, projectId, "name");
    }

    private Project stubUpdateTarget(
            UUID organizationId,
            UUID workspaceId,
            UUID projectId,
            String currentName,
            String currentDescription
    ) {
        Workspace workspace = org.mockito.Mockito.mock(Workspace.class);
        Project project = org.mockito.Mockito.mock(Project.class);
        when(workspaceRepository.findByIdAndOrganizationId(workspaceId, organizationId))
                .thenReturn(Optional.of(workspace));
        when(projectRepository.findByIdAndWorkspaceIdAndWorkspaceOrganizationId(
                projectId,
                workspaceId,
                organizationId
        )).thenReturn(Optional.of(project));
        when(project.getName()).thenReturn(currentName);
        when(project.getDescription()).thenReturn(currentDescription);
        return project;
    }

    private void verifyUpdatedEvent(UUID organizationId, UUID projectId, String... changedFields) {
        org.mockito.ArgumentCaptor<ActivityMetadata> metadataCaptor =
                org.mockito.ArgumentCaptor.forClass(ActivityMetadata.class);
        verify(activityService).recordEvent(
                org.mockito.ArgumentMatchers.eq(organizationId),
                org.mockito.ArgumentMatchers.eq(ActivityEventType.PROJECT_UPDATED),
                org.mockito.ArgumentMatchers.eq(ActivityResourceType.PROJECT),
                org.mockito.ArgumentMatchers.eq(projectId),
                metadataCaptor.capture()
        );
        assertEquals(
                java.util.Map.of("changedFields", java.util.List.of(changedFields)),
                metadataCaptor.getValue().values()
        );
    }
}

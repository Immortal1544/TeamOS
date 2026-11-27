package com.teamos.workspace.service;

import com.teamos.activity.entity.ActivityEventType;
import com.teamos.activity.entity.ActivityMetadata;
import com.teamos.activity.entity.ActivityResourceType;
import com.teamos.activity.service.ActivityService;
import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.membership.service.OrganizationPermission;
import com.teamos.organization.entity.Organization;
import com.teamos.workspace.entity.Workspace;
import com.teamos.workspace.repository.WorkspaceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkspaceServiceTest {

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private MembershipAuthorizationService authorizationService;

    @Mock
    private ActivityService activityService;

    @InjectMocks
    private WorkspaceService workspaceService;

    @Test
    void createRequiresResourceManagementAndTrimsName() {
        UUID organizationId = UUID.randomUUID();
        Membership membership = org.mockito.Mockito.mock(Membership.class);
        Organization organization = org.mockito.Mockito.mock(Organization.class);
        Workspace savedWorkspace = org.mockito.Mockito.mock(Workspace.class);
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.MANAGE_RESOURCES
        )).thenReturn(membership);
        when(membership.getOrganization()).thenReturn(organization);
        when(workspaceRepository.saveAndFlush(any(Workspace.class))).thenReturn(savedWorkspace);

        Workspace result = workspaceService.create(organizationId, "  Product  ");

        assertEquals(savedWorkspace, result);
        verify(authorizationService).requirePermission(
                organizationId,
                OrganizationPermission.MANAGE_RESOURCES
        );
        verify(workspaceRepository).saveAndFlush(any(Workspace.class));
    }

    @Test
    void createDoesNotPersistWhenAuthorizationFails() {
        UUID organizationId = UUID.randomUUID();
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.MANAGE_RESOURCES
        )).thenThrow(new AccessDeniedException("Access denied"));

        assertThrows(
                AccessDeniedException.class,
                () -> workspaceService.create(organizationId, "Product")
        );

        verify(workspaceRepository, never()).saveAndFlush(any(Workspace.class));
    }

    @Test
    void renameScopesLookupAndRequiresResourceManagement() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        Workspace workspace = org.mockito.Mockito.mock(Workspace.class);
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        )).thenReturn(org.mockito.Mockito.mock(Membership.class));
        when(workspaceRepository.findByIdAndOrganizationId(workspaceId, organizationId))
                .thenReturn(Optional.of(workspace));
        UUID persistedWorkspaceId = UUID.randomUUID();
        when(workspace.getId()).thenReturn(persistedWorkspaceId);
        when(workspace.getName()).thenReturn("Existing");

        Workspace result = workspaceService.rename(organizationId, workspaceId, "  Renamed  ");

        assertEquals(workspace, result);
        verify(workspaceRepository).findByIdAndOrganizationId(workspaceId, organizationId);
        verify(authorizationService).requirePermission(
                organizationId,
                OrganizationPermission.MANAGE_RESOURCES
        );
        verify(workspace).rename("Renamed");
        org.mockito.ArgumentCaptor<ActivityMetadata> metadataCaptor =
                org.mockito.ArgumentCaptor.forClass(ActivityMetadata.class);
        verify(activityService).recordEvent(
                eq(organizationId),
                eq(ActivityEventType.WORKSPACE_RENAMED),
                eq(ActivityResourceType.WORKSPACE),
                eq(persistedWorkspaceId),
                metadataCaptor.capture()
        );
        assertEquals(
                java.util.Map.of("changedFields", java.util.List.of("name")),
                metadataCaptor.getValue().values()
        );
    }

    @Test
    void unchangedNameDoesNotRenameOrRecordActivity() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        Workspace workspace = org.mockito.Mockito.mock(Workspace.class);
        when(workspaceRepository.findByIdAndOrganizationId(workspaceId, organizationId))
                .thenReturn(Optional.of(workspace));
        when(workspace.getName()).thenReturn("Product");

        assertEquals(
                workspace,
                workspaceService.rename(organizationId, workspaceId, "Product")
        );

        verify(workspace, never()).rename(any());
        verifyNoInteractions(activityService);
    }

    @Test
    void normalizedNameEqualToCurrentNameDoesNotRecordActivity() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        Workspace workspace = org.mockito.Mockito.mock(Workspace.class);
        when(workspaceRepository.findByIdAndOrganizationId(workspaceId, organizationId))
                .thenReturn(Optional.of(workspace));
        when(workspace.getName()).thenReturn("Product");

        workspaceService.rename(organizationId, workspaceId, "  Product  ");

        verify(workspace, never()).rename(any());
        verifyNoInteractions(activityService);
    }

    @Test
    void renameForWorkspaceOutsideOrganizationReturnsNotFoundWithoutActivity() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        when(workspaceRepository.findByIdAndOrganizationId(workspaceId, organizationId))
                .thenReturn(Optional.empty());

        assertThrows(
                TenantResourceNotFoundException.class,
                () -> workspaceService.rename(organizationId, workspaceId, "Renamed")
        );

        verify(authorizationService).requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        );
        verify(authorizationService, never()).requirePermission(
                organizationId,
                OrganizationPermission.MANAGE_RESOURCES
        );
        verifyNoInteractions(activityService);
    }
}

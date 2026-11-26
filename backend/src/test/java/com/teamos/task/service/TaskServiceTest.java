package com.teamos.task.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.membership.service.MembershipService;
import com.teamos.membership.service.OrganizationPermission;
import com.teamos.project.entity.Project;
import com.teamos.project.repository.ProjectRepository;
import com.teamos.task.entity.Task;
import com.teamos.task.entity.TaskPriority;
import com.teamos.task.entity.TaskStatus;
import com.teamos.task.repository.TaskRepository;
import com.teamos.user.entity.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TaskServiceTest {

    @Mock
    private TaskRepository taskRepository;

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private MembershipAuthorizationService authorizationService;

    @Mock
    private MembershipService membershipService;

    @InjectMocks
    private TaskService taskService;

    @Test
    void createRequiresManagementScopesParentsAndValidatesAssigneeMembership() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID assigneeId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        User assignee = org.mockito.Mockito.mock(User.class);
        when(projectRepository.findByIdAndWorkspaceIdAndWorkspaceOrganizationId(
                projectId,
                workspaceId,
                organizationId
        )).thenReturn(Optional.of(project));
        when(membershipService.requireActiveMembershipForUser(assigneeId, organizationId))
                .thenReturn(assignee);
        Task savedTask = org.mockito.Mockito.mock(Task.class);
        when(taskRepository.saveAndFlush(any(Task.class))).thenReturn(savedTask);

        Task result = taskService.create(
                organizationId,
                workspaceId,
                projectId,
                "  Review release  ",
                "Description",
                TaskPriority.HIGH,
                LocalDate.of(2027, 4, 5),
                3,
                assigneeId
        );

        ArgumentCaptor<Task> taskCaptor = ArgumentCaptor.forClass(Task.class);
        verify(taskRepository).saveAndFlush(taskCaptor.capture());
        Task createdTask = taskCaptor.getValue();
        assertEquals(project, createdTask.getProject());
        assertEquals("Review release", createdTask.getTitle());
        assertEquals("Description", createdTask.getDescription());
        assertEquals(TaskStatus.TODO, createdTask.getStatus());
        assertEquals(TaskPriority.HIGH, createdTask.getPriority());
        assertEquals(LocalDate.of(2027, 4, 5), createdTask.getDueDate());
        assertEquals(3, createdTask.getPosition());
        assertEquals(assignee, createdTask.getAssignee());
        assertEquals(savedTask, result);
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

        assertThrows(AccessDeniedException.class, () -> taskService.create(
                organizationId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "Task",
                null,
                TaskPriority.MEDIUM,
                null,
                0,
                null
        ));

        verify(projectRepository, never()).findByIdAndWorkspaceIdAndWorkspaceOrganizationId(
                any(),
                any(),
                any()
        );
        verify(taskRepository, never()).saveAndFlush(any(Task.class));
    }

    @Test
    void memberCanUpdateCollaborativeFieldsButCannotAssign() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task task = org.mockito.Mockito.mock(Task.class);
        stubScopedTask(organizationId, workspaceId, projectId, taskId, project, task);
        when(task.getDescription()).thenReturn("Description");
        when(task.getPriority()).thenReturn(TaskPriority.MEDIUM);
        when(task.getDueDate()).thenReturn(null);
        when(task.getPosition()).thenReturn(0);

        Task result = taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        true, "Changed", false, null, true, TaskStatus.DONE,
                        false, null, false, null, false, null, false, null
                )
        );

        assertEquals(task, result);
        verify(authorizationService).requirePermission(
                organizationId,
                OrganizationPermission.COLLABORATE_ON_TASKS
        );
        verify(task).updateCollaborativeFields(
                "Changed",
                "Description",
                TaskStatus.DONE,
                TaskPriority.MEDIUM,
                null,
                0
        );
        verify(task, never()).assignTo(any());
        verify(membershipService, never()).requireActiveMembershipForUser(any(), any());
    }

    @Test
    void memberAssignmentIsDeniedBeforeAnyTaskMutation() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        Task task = org.mockito.Mockito.mock(Task.class);
        stubScopedTask(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                org.mockito.Mockito.mock(Project.class),
                task
        );
        org.mockito.Mockito.doThrow(new AccessDeniedException("Access denied"))
                .when(authorizationService)
                .requirePermission(organizationId, OrganizationPermission.MANAGE_RESOURCES);

        assertThrows(AccessDeniedException.class, () -> taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        true, "Must not change", false, null, false, null,
                        false, null, false, null, false, null, true, UUID.randomUUID()
                )
        ));

        verify(task, never()).updateCollaborativeFields(any(), any(), any(), any(), any(), any());
        verify(task, never()).assignTo(any());
        verify(membershipService, never()).requireActiveMembershipForUser(any(), any());
    }

    @Test
    void invalidAssigneeDoesNotModifyTask() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID assigneeId = UUID.randomUUID();
        Task task = org.mockito.Mockito.mock(Task.class);
        stubScopedTask(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                org.mockito.Mockito.mock(Project.class),
                task
        );
        when(membershipService.requireActiveMembershipForUser(assigneeId, organizationId))
                .thenThrow(new TenantResourceNotFoundException());

        assertThrows(TenantResourceNotFoundException.class, () -> taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        false, null, false, null, false, null,
                        false, null, false, null, false, null, true, assigneeId
                )
        ));

        verify(task, never()).updateCollaborativeFields(any(), any(), any(), any(), any(), any());
        verify(task, never()).assignTo(any());
    }

    @Test
    void mismatchedProjectHierarchyReturnsNotFoundBeforeTaskLookup() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        when(projectRepository.findByIdAndWorkspaceIdAndWorkspaceOrganizationId(
                projectId,
                workspaceId,
                organizationId
        )).thenReturn(Optional.empty());

        assertThrows(TenantResourceNotFoundException.class, () -> taskService.findById(
                organizationId,
                workspaceId,
                projectId,
                taskId
        ));

        verify(taskRepository, never())
                .findByIdAndProjectIdAndProjectWorkspaceIdAndProjectWorkspaceOrganizationId(
                        any(),
                        any(),
                        any(),
                        any()
                );
    }

    private void stubScopedTask(
            UUID organizationId,
            UUID workspaceId,
            UUID projectId,
            UUID taskId,
            Project project,
            Task task
    ) {
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        )).thenReturn(org.mockito.Mockito.mock(com.teamos.membership.entity.Membership.class));
        when(projectRepository.findByIdAndWorkspaceIdAndWorkspaceOrganizationId(
                projectId,
                workspaceId,
                organizationId
        )).thenReturn(Optional.of(project));
        when(taskRepository.findByIdAndProjectIdAndProjectWorkspaceIdAndProjectWorkspaceOrganizationId(
                taskId,
                projectId,
                workspaceId,
                organizationId
        )).thenReturn(Optional.of(task));
    }
}

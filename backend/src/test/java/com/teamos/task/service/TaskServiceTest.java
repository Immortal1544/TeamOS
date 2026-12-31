package com.teamos.task.service;

import com.teamos.activity.entity.ActivityEventType;
import com.teamos.activity.entity.ActivityMetadata;
import com.teamos.activity.entity.ActivityResourceType;
import com.teamos.activity.service.ActivityService;
import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.membership.service.MembershipService;
import com.teamos.membership.service.OrganizationPermission;
import com.teamos.notification.entity.NotificationType;
import com.teamos.notification.service.NotificationService;
import com.teamos.project.entity.Project;
import com.teamos.project.repository.ProjectRepository;
import com.teamos.security.CurrentUserProvider;
import com.teamos.task.entity.Task;
import com.teamos.task.entity.TaskPriority;
import com.teamos.task.entity.TaskStatus;
import com.teamos.task.repository.TaskRepository;
import com.teamos.user.entity.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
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

    @Mock
    private ActivityService activityService;

    @Mock
    private NotificationService notificationService;

    @Mock
    private CurrentUserProvider currentUserProvider;

    @InjectMocks
    private TaskService taskService;

    @Test
    void createRequiresManagementScopesParentsAndValidatesAssigneeMembership() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID assigneeId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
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
        UUID taskId = UUID.randomUUID();
        when(savedTask.getId()).thenReturn(taskId);
        when(assignee.getId()).thenReturn(assigneeId);
        when(currentUserProvider.getCurrentUserId()).thenReturn(actorId);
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
        verify(activityService).recordEvent(
                organizationId,
                ActivityEventType.TASK_CREATED,
                ActivityResourceType.TASK,
                taskId,
                null
        );
        assertEquals(
                Map.of("newAssigneeId", assigneeId.toString()),
                verifyEvent(organizationId, ActivityEventType.TASK_ASSIGNED, taskId).values()
        );
        verify(notificationService).createNotification(
                organizationId,
                taskId,
                assigneeId,
                NotificationType.TASK_ASSIGNED
        );
        verifyNoMoreInteractions(notificationService);
        verifyNoMoreInteractions(activityService);
    }

    @Test
    void createWithoutAssigneeRecordsOnlyTaskCreated() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task savedTask = org.mockito.Mockito.mock(Task.class);
        when(projectRepository.findByIdAndWorkspaceIdAndWorkspaceOrganizationId(
                projectId,
                workspaceId,
                organizationId
        )).thenReturn(Optional.of(project));
        when(savedTask.getId()).thenReturn(taskId);
        when(taskRepository.saveAndFlush(any(Task.class))).thenReturn(savedTask);

        Task result = taskService.create(
                organizationId,
                workspaceId,
                projectId,
                "Task",
                null,
                TaskPriority.MEDIUM,
                null,
                0,
                null
        );

        assertEquals(savedTask, result);
        verify(activityService).recordEvent(
                organizationId,
                ActivityEventType.TASK_CREATED,
                ActivityResourceType.TASK,
                taskId,
                null
        );
        verifyNoInteractions(notificationService);
        verifyNoMoreInteractions(activityService);
    }

    @Test
    void activityRecordingFailurePropagatesFromTaskCreation() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task savedTask = org.mockito.Mockito.mock(Task.class);
        when(projectRepository.findByIdAndWorkspaceIdAndWorkspaceOrganizationId(
                projectId,
                workspaceId,
                organizationId
        )).thenReturn(Optional.of(project));
        when(savedTask.getId()).thenReturn(taskId);
        when(taskRepository.saveAndFlush(any(Task.class))).thenReturn(savedTask);
        org.mockito.Mockito.doThrow(new IllegalStateException("Activity write failed"))
                .when(activityService)
                .recordEvent(
                        organizationId,
                        ActivityEventType.TASK_CREATED,
                        ActivityResourceType.TASK,
                        taskId,
                        null
                );

        assertThrows(IllegalStateException.class, () -> taskService.create(
                organizationId,
                workspaceId,
                projectId,
                "Task",
                null,
                TaskPriority.MEDIUM,
                null,
                0,
                null
        ));

        verify(taskRepository).saveAndFlush(any(Task.class));
        verify(activityService).recordEvent(
                organizationId,
                ActivityEventType.TASK_CREATED,
                ActivityResourceType.TASK,
                taskId,
                null
        );
        verifyNoMoreInteractions(activityService);
    }

    @Test
    void createSuppressesNotificationWhenActorIsTheAssignee() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        User assignee = org.mockito.Mockito.mock(User.class);
        Task savedTask = org.mockito.Mockito.mock(Task.class);
        when(projectRepository.findByIdAndWorkspaceIdAndWorkspaceOrganizationId(
                projectId,
                workspaceId,
                organizationId
        )).thenReturn(Optional.of(project));
        when(membershipService.requireActiveMembershipForUser(actorId, organizationId))
                .thenReturn(assignee);
        when(assignee.getId()).thenReturn(actorId);
        when(savedTask.getId()).thenReturn(taskId);
        when(taskRepository.saveAndFlush(any(Task.class))).thenReturn(savedTask);
        when(currentUserProvider.getCurrentUserId()).thenReturn(actorId);

        taskService.create(
                organizationId,
                workspaceId,
                projectId,
                "Task",
                null,
                TaskPriority.MEDIUM,
                null,
                0,
                actorId
        );

        assertEquals(
                Map.of("newAssigneeId", actorId.toString()),
                verifyEvent(organizationId, ActivityEventType.TASK_ASSIGNED, taskId).values()
        );
        verifyNoInteractions(notificationService);
    }

    @Test
    void notificationFailurePropagatesFromTaskCreation() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID assigneeId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        User assignee = org.mockito.Mockito.mock(User.class);
        Task savedTask = org.mockito.Mockito.mock(Task.class);
        when(projectRepository.findByIdAndWorkspaceIdAndWorkspaceOrganizationId(
                projectId,
                workspaceId,
                organizationId
        )).thenReturn(Optional.of(project));
        when(membershipService.requireActiveMembershipForUser(assigneeId, organizationId))
                .thenReturn(assignee);
        when(assignee.getId()).thenReturn(assigneeId);
        when(savedTask.getId()).thenReturn(taskId);
        when(taskRepository.saveAndFlush(any(Task.class))).thenReturn(savedTask);
        when(currentUserProvider.getCurrentUserId()).thenReturn(actorId);
        org.mockito.Mockito.doThrow(new IllegalStateException("Notification write failed"))
                .when(notificationService)
                .createNotification(
                        organizationId,
                        taskId,
                        assigneeId,
                        NotificationType.TASK_ASSIGNED
                );

        assertThrows(IllegalStateException.class, () -> taskService.create(
                organizationId,
                workspaceId,
                projectId,
                "Task",
                null,
                TaskPriority.MEDIUM,
                null,
                0,
                assigneeId
        ));

        verify(taskRepository).saveAndFlush(any(Task.class));
        verify(notificationService).createNotification(
                organizationId,
                taskId,
                assigneeId,
                NotificationType.TASK_ASSIGNED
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
        verifyNoInteractions(activityService);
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
        stubTaskState(
                task,
                "Existing task",
                "Description",
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                null,
                0,
                null
        );
        when(task.getId()).thenReturn(taskId);

        Task result = taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        0L,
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
        assertEquals(
                Map.of("changedFields", List.of("title")),
                verifyEvent(organizationId, ActivityEventType.TASK_UPDATED, taskId).values()
        );
        assertEquals(
                Map.of("oldStatus", "TODO", "newStatus", "DONE"),
                verifyEvent(organizationId, ActivityEventType.TASK_STATUS_CHANGED, taskId).values()
        );
        verifyNoMoreInteractions(activityService);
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
                        0L,
                        true, "Must not change", false, null, false, null,
                        false, null, false, null, false, null, true, UUID.randomUUID()
                )
        ));

        verify(task, never()).updateCollaborativeFields(any(), any(), any(), any(), any(), any());
        verify(task, never()).assignTo(any());
        verify(membershipService, never()).requireActiveMembershipForUser(any(), any());
        verifyNoInteractions(activityService);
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
                        0L,
                        false, null, false, null, false, null,
                        false, null, false, null, false, null, true, assigneeId
                )
        ));

        verify(task, never()).updateCollaborativeFields(any(), any(), any(), any(), any(), any());
        verify(task, never()).assignTo(any());
        verifyNoInteractions(activityService);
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
        verifyNoInteractions(activityService);
    }

    @ParameterizedTest
    @MethodSource("ordinaryFieldUpdates")
    void eachChangedOrdinaryFieldProducesItsOwnTaskUpdatedEvent(
            String changedField,
            TaskUpdateCommand update
    ) {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task task = org.mockito.Mockito.mock(Task.class);
        stubScopedTask(organizationId, workspaceId, projectId, taskId, project, task);
        stubTaskState(
                task,
                "Existing title",
                "Existing description",
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                LocalDate.of(2026, 11, 1),
                3,
                null
        );
        when(task.getId()).thenReturn(taskId);

        taskService.update(organizationId, workspaceId, projectId, taskId, update);

        assertEquals(
                Map.of("changedFields", List.of(changedField)),
                verifyEvent(organizationId, ActivityEventType.TASK_UPDATED, taskId).values()
        );
        verifyNoMoreInteractions(activityService);
    }

    @Test
    void multipleOrdinaryChangesProduceOneEventInDeterministicFieldOrder() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task task = org.mockito.Mockito.mock(Task.class);
        stubScopedTask(organizationId, workspaceId, projectId, taskId, project, task);
        stubTaskState(
                task,
                "Existing title",
                "Existing description",
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                LocalDate.of(2026, 11, 1),
                3,
                null
        );
        when(task.getId()).thenReturn(taskId);

        taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        0L,
                        true, "Updated title",
                        true, "Updated description",
                        false, null,
                        true, TaskPriority.HIGH,
                        true, LocalDate.of(2026, 12, 1),
                        true, 8,
                        false, null
                )
        );

        assertEquals(
                Map.of("changedFields", List.of(
                        "title",
                        "description",
                        "priority",
                        "dueDate",
                        "position"
                )),
                verifyEvent(organizationId, ActivityEventType.TASK_UPDATED, taskId).values()
        );
        verifyNoMoreInteractions(activityService);
    }

    @Test
    void statusOnlyChangeRecordsTransitionWithoutTaskUpdated() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task task = org.mockito.Mockito.mock(Task.class);
        stubScopedTask(organizationId, workspaceId, projectId, taskId, project, task);
        stubTaskState(
                task,
                "Existing title",
                "Existing description",
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                null,
                0,
                null
        );
        when(task.getId()).thenReturn(taskId);

        taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        0L,
                        false, null, false, null, true, TaskStatus.DONE,
                        false, null, false, null, false, null, false, null
                )
        );

        assertEquals(
                Map.of("oldStatus", "TODO", "newStatus", "DONE"),
                verifyEvent(organizationId, ActivityEventType.TASK_STATUS_CHANGED, taskId).values()
        );
        verifyNoMoreInteractions(activityService);
    }

    @Test
    void assigningAnUnassignedTaskRecordsNewAssigneeId() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID assigneeId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task task = org.mockito.Mockito.mock(Task.class);
        User assignee = org.mockito.Mockito.mock(User.class);
        stubScopedTask(organizationId, workspaceId, projectId, taskId, project, task);
        stubTaskState(
                task,
                "Existing title",
                "Existing description",
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                null,
                0,
                null
        );
        when(task.getId()).thenReturn(taskId);
        when(assignee.getId()).thenReturn(assigneeId);
        when(membershipService.requireActiveMembershipForUser(assigneeId, organizationId))
                .thenReturn(assignee);
        when(currentUserProvider.getCurrentUserId()).thenReturn(actorId);

        taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        0L,
                        false, null, false, null, false, null,
                        false, null, false, null, false, null, true, assigneeId
                )
        );

        verify(task).assignTo(assignee);
        assertEquals(
                Map.of("newAssigneeId", assigneeId.toString()),
                verifyEvent(organizationId, ActivityEventType.TASK_ASSIGNED, taskId).values()
        );
        verify(notificationService).createNotification(
                organizationId,
                taskId,
                assigneeId,
                NotificationType.TASK_ASSIGNED
        );
        verifyNoMoreInteractions(notificationService);
        verifyNoMoreInteractions(activityService);
    }

    @Test
    void notificationFailurePropagatesFromTaskUpdate() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID assigneeId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task task = org.mockito.Mockito.mock(Task.class);
        User assignee = org.mockito.Mockito.mock(User.class);
        stubScopedTask(organizationId, workspaceId, projectId, taskId, project, task);
        stubTaskState(
                task,
                "Existing title",
                "Existing description",
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                null,
                0,
                null
        );
        when(task.getId()).thenReturn(taskId);
        when(assignee.getId()).thenReturn(assigneeId);
        when(membershipService.requireActiveMembershipForUser(assigneeId, organizationId))
                .thenReturn(assignee);
        when(currentUserProvider.getCurrentUserId()).thenReturn(UUID.randomUUID());
        org.mockito.Mockito.doThrow(new IllegalStateException("Notification write failed"))
                .when(notificationService)
                .createNotification(
                        organizationId,
                        taskId,
                        assigneeId,
                        NotificationType.TASK_ASSIGNED
                );

        assertThrows(IllegalStateException.class, () -> taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        0L,
                        false, null, false, null, false, null,
                        false, null, false, null, false, null, true, assigneeId
                )
        ));

        verify(task).assignTo(assignee);
        verify(notificationService).createNotification(
                organizationId,
                taskId,
                assigneeId,
                NotificationType.TASK_ASSIGNED
        );
    }

    @Test
    void reassigningTaskRecordsOldAndNewAssigneeIds() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID oldAssigneeId = UUID.randomUUID();
        UUID newAssigneeId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task task = org.mockito.Mockito.mock(Task.class);
        User oldAssignee = org.mockito.Mockito.mock(User.class);
        User newAssignee = org.mockito.Mockito.mock(User.class);
        stubScopedTask(organizationId, workspaceId, projectId, taskId, project, task);
        stubTaskState(
                task,
                "Existing title",
                "Existing description",
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                null,
                0,
                oldAssignee
        );
        when(task.getId()).thenReturn(taskId);
        when(oldAssignee.getId()).thenReturn(oldAssigneeId);
        when(newAssignee.getId()).thenReturn(newAssigneeId);
        when(membershipService.requireActiveMembershipForUser(newAssigneeId, organizationId))
                .thenReturn(newAssignee);
        when(currentUserProvider.getCurrentUserId()).thenReturn(actorId);

        taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        0L,
                        false, null, false, null, false, null,
                        false, null, false, null, false, null, true, newAssigneeId
                )
        );

        verify(task).assignTo(newAssignee);
        assertEquals(
                Map.of(
                        "oldAssigneeId", oldAssigneeId.toString(),
                        "newAssigneeId", newAssigneeId.toString()
                ),
                verifyEvent(organizationId, ActivityEventType.TASK_REASSIGNED, taskId).values()
        );
        verify(notificationService).createNotification(
                organizationId,
                taskId,
                newAssigneeId,
                NotificationType.TASK_REASSIGNED
        );
        verifyNoMoreInteractions(notificationService);
        verifyNoMoreInteractions(activityService);
    }

    @Test
    void assigningTaskToCurrentActorDoesNotCreateNotification() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task task = org.mockito.Mockito.mock(Task.class);
        User assignee = org.mockito.Mockito.mock(User.class);
        stubScopedTask(organizationId, workspaceId, projectId, taskId, project, task);
        stubTaskState(
                task,
                "Existing title",
                "Existing description",
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                null,
                0,
                null
        );
        when(task.getId()).thenReturn(taskId);
        when(assignee.getId()).thenReturn(actorId);
        when(membershipService.requireActiveMembershipForUser(actorId, organizationId))
                .thenReturn(assignee);
        when(currentUserProvider.getCurrentUserId()).thenReturn(actorId);

        taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        0L,
                        false, null, false, null, false, null,
                        false, null, false, null, false, null, true, actorId
                )
        );

        assertEquals(
                Map.of("newAssigneeId", actorId.toString()),
                verifyEvent(organizationId, ActivityEventType.TASK_ASSIGNED, taskId).values()
        );
        verifyNoInteractions(notificationService);
    }

    @Test
    void reassigningTaskToCurrentActorDoesNotCreateNotification() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID oldAssigneeId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task task = org.mockito.Mockito.mock(Task.class);
        User oldAssignee = org.mockito.Mockito.mock(User.class);
        User newAssignee = org.mockito.Mockito.mock(User.class);
        stubScopedTask(organizationId, workspaceId, projectId, taskId, project, task);
        stubTaskState(
                task,
                "Existing title",
                "Existing description",
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                null,
                0,
                oldAssignee
        );
        when(task.getId()).thenReturn(taskId);
        when(oldAssignee.getId()).thenReturn(oldAssigneeId);
        when(newAssignee.getId()).thenReturn(actorId);
        when(membershipService.requireActiveMembershipForUser(actorId, organizationId))
                .thenReturn(newAssignee);
        when(currentUserProvider.getCurrentUserId()).thenReturn(actorId);

        taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        0L,
                        false, null, false, null, false, null,
                        false, null, false, null, false, null, true, actorId
                )
        );

        assertEquals(
                Map.of(
                        "oldAssigneeId", oldAssigneeId.toString(),
                        "newAssigneeId", actorId.toString()
                ),
                verifyEvent(organizationId, ActivityEventType.TASK_REASSIGNED, taskId).values()
        );
        verifyNoInteractions(notificationService);
    }

    @Test
    void unassigningTaskRecordsOldAssigneeId() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID oldAssigneeId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task task = org.mockito.Mockito.mock(Task.class);
        User oldAssignee = org.mockito.Mockito.mock(User.class);
        stubScopedTask(organizationId, workspaceId, projectId, taskId, project, task);
        stubTaskState(
                task,
                "Existing title",
                "Existing description",
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                null,
                0,
                oldAssignee
        );
        when(task.getId()).thenReturn(taskId);
        when(oldAssignee.getId()).thenReturn(oldAssigneeId);

        taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        0L,
                        false, null, false, null, false, null,
                        false, null, false, null, false, null, true, null
                )
        );

        verify(task).assignTo(null);
        assertEquals(
                Map.of("oldAssigneeId", oldAssigneeId.toString()),
                verifyEvent(organizationId, ActivityEventType.TASK_UNASSIGNED, taskId).values()
        );
        verifyNoInteractions(notificationService);
        verifyNoMoreInteractions(activityService);
    }

    @Test
    void combinedPatchRecordsOrdinaryStatusAndAssignmentEventsInOrder() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID newAssigneeId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task task = org.mockito.Mockito.mock(Task.class);
        User assignee = org.mockito.Mockito.mock(User.class);
        stubScopedTask(organizationId, workspaceId, projectId, taskId, project, task);
        stubTaskState(
                task,
                "Existing title",
                "Existing description",
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                null,
                0,
                null
        );
        when(task.getId()).thenReturn(taskId);
        when(assignee.getId()).thenReturn(newAssigneeId);
        when(membershipService.requireActiveMembershipForUser(newAssigneeId, organizationId))
                .thenReturn(assignee);
        when(currentUserProvider.getCurrentUserId()).thenReturn(UUID.randomUUID());

        taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        0L,
                        true, "Updated title", false, null, true, TaskStatus.DONE,
                        false, null, false, null, false, null, true, newAssigneeId
                )
        );

        InOrder eventOrder = inOrder(activityService);
        ArgumentCaptor<ActivityMetadata> ordinaryMetadata =
                ArgumentCaptor.forClass(ActivityMetadata.class);
        ArgumentCaptor<ActivityMetadata> statusMetadata =
                ArgumentCaptor.forClass(ActivityMetadata.class);
        ArgumentCaptor<ActivityMetadata> assignmentMetadata =
                ArgumentCaptor.forClass(ActivityMetadata.class);
        eventOrder.verify(activityService).recordEvent(
                eq(organizationId),
                eq(ActivityEventType.TASK_UPDATED),
                eq(ActivityResourceType.TASK),
                eq(taskId),
                ordinaryMetadata.capture()
        );
        eventOrder.verify(activityService).recordEvent(
                eq(organizationId),
                eq(ActivityEventType.TASK_STATUS_CHANGED),
                eq(ActivityResourceType.TASK),
                eq(taskId),
                statusMetadata.capture()
        );
        eventOrder.verify(activityService).recordEvent(
                eq(organizationId),
                eq(ActivityEventType.TASK_ASSIGNED),
                eq(ActivityResourceType.TASK),
                eq(taskId),
                assignmentMetadata.capture()
        );
        eventOrder.verifyNoMoreInteractions();
        assertEquals(
                Map.of("changedFields", List.of("title")),
                ordinaryMetadata.getValue().values()
        );
        assertEquals(
                Map.of("oldStatus", "TODO", "newStatus", "DONE"),
                statusMetadata.getValue().values()
        );
        assertEquals(
                Map.of("newAssigneeId", newAssigneeId.toString()),
                assignmentMetadata.getValue().values()
        );
        verify(notificationService).createNotification(
                organizationId,
                taskId,
                newAssigneeId,
                NotificationType.TASK_ASSIGNED
        );
        verifyNoMoreInteractions(notificationService);
    }

    @Test
    void unchangedFieldIsExcludedWhenAnotherOrdinaryFieldChanges() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task task = org.mockito.Mockito.mock(Task.class);
        stubScopedTask(organizationId, workspaceId, projectId, taskId, project, task);
        stubTaskState(
                task,
                "Existing title",
                "Existing description",
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                null,
                0,
                null
        );
        when(task.getId()).thenReturn(taskId);

        taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        0L,
                        true, "Existing title",
                        true, "Updated description",
                        false, null, false, null, false, null, false, null, false, null
                )
        );

        assertEquals(
                Map.of("changedFields", List.of("description")),
                verifyEvent(organizationId, ActivityEventType.TASK_UPDATED, taskId).values()
        );
        verifyNoMoreInteractions(activityService);
    }

    @Test
    void noOpPatchWithUnchangedValuesRecordsNoEvents() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID assigneeId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task task = org.mockito.Mockito.mock(Task.class);
        User assignee = org.mockito.Mockito.mock(User.class);
        stubScopedTask(organizationId, workspaceId, projectId, taskId, project, task);
        stubTaskState(
                task,
                "Existing title",
                "Existing description",
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                LocalDate.of(2026, 11, 1),
                3,
                assignee
        );
        when(assignee.getId()).thenReturn(assigneeId);
        when(membershipService.requireActiveMembershipForUser(assigneeId, organizationId))
                .thenReturn(assignee);

        taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        0L,
                        true, "Existing title",
                        true, "Existing description",
                        true, TaskStatus.TODO,
                        true, TaskPriority.MEDIUM,
                        true, LocalDate.of(2026, 11, 1),
                        true, 3,
                        true, assigneeId
                )
        );

        verifyNoInteractions(activityService);
        verifyNoInteractions(notificationService);
    }

    @Test
    void explicitNullDescriptionDueDateAndAssigneeAreRecordedAsClears() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID oldAssigneeId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task task = org.mockito.Mockito.mock(Task.class);
        User oldAssignee = org.mockito.Mockito.mock(User.class);
        stubScopedTask(organizationId, workspaceId, projectId, taskId, project, task);
        stubTaskState(
                task,
                "Existing title",
                "Existing description",
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                LocalDate.of(2026, 11, 1),
                3,
                oldAssignee
        );
        when(task.getId()).thenReturn(taskId);
        when(oldAssignee.getId()).thenReturn(oldAssigneeId);

        taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        0L,
                        false, null, true, null, false, null,
                        false, null, true, null, false, null, true, null
                )
        );

        verify(task).updateCollaborativeFields(
                "Existing title",
                null,
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                null,
                3
        );
        verify(task).assignTo(null);
        assertEquals(
                Map.of("changedFields", List.of("description", "dueDate")),
                verifyEvent(organizationId, ActivityEventType.TASK_UPDATED, taskId).values()
        );
        assertEquals(
                Map.of("oldAssigneeId", oldAssigneeId.toString()),
                verifyEvent(organizationId, ActivityEventType.TASK_UNASSIGNED, taskId).values()
        );
        verifyNoMoreInteractions(activityService);
    }

    @Test
    void omittedFieldsRemainUnchangedAndAreNotIncludedInMetadata() {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        Project project = org.mockito.Mockito.mock(Project.class);
        Task task = org.mockito.Mockito.mock(Task.class);
        stubScopedTask(organizationId, workspaceId, projectId, taskId, project, task);
        LocalDate oldDueDate = LocalDate.of(2026, 11, 1);
        stubTaskState(
                task,
                "Existing title",
                "Existing description",
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                oldDueDate,
                3,
                null
        );
        when(task.getId()).thenReturn(taskId);

        taskService.update(
                organizationId,
                workspaceId,
                projectId,
                taskId,
                new TaskUpdateCommand(
                        0L,
                        true, "Updated title", false, null, false, null,
                        false, null, false, null, false, null, false, null
                )
        );

        verify(task).updateCollaborativeFields(
                "Updated title",
                "Existing description",
                TaskStatus.TODO,
                TaskPriority.MEDIUM,
                oldDueDate,
                3
        );
        verify(task, never()).assignTo(any());
        assertEquals(
                Map.of("changedFields", List.of("title")),
                verifyEvent(organizationId, ActivityEventType.TASK_UPDATED, taskId).values()
        );
        verifyNoMoreInteractions(activityService);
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

    private void stubTaskState(
            Task task,
            String title,
            String description,
            TaskStatus status,
            TaskPriority priority,
            LocalDate dueDate,
            Integer position,
            User assignee
    ) {
        when(task.getTitle()).thenReturn(title);
        when(task.getDescription()).thenReturn(description);
        when(task.getStatus()).thenReturn(status);
        when(task.getPriority()).thenReturn(priority);
        when(task.getDueDate()).thenReturn(dueDate);
        when(task.getPosition()).thenReturn(position);
        when(task.getAssignee()).thenReturn(assignee);
    }

    private ActivityMetadata verifyEvent(
            UUID organizationId,
            ActivityEventType eventType,
            UUID taskId
    ) {
        ArgumentCaptor<ActivityMetadata> metadataCaptor =
                ArgumentCaptor.forClass(ActivityMetadata.class);
        verify(activityService).recordEvent(
                eq(organizationId),
                eq(eventType),
                eq(ActivityResourceType.TASK),
                eq(taskId),
                metadataCaptor.capture()
        );
        return metadataCaptor.getValue();
    }

    private static Stream<Arguments> ordinaryFieldUpdates() {
        return Stream.of(
                Arguments.of("title", new TaskUpdateCommand(
                        0L,
                        true, "Updated title", false, null, false, null,
                        false, null, false, null, false, null, false, null
                )),
                Arguments.of("description", new TaskUpdateCommand(
                        0L,
                        false, null, true, "Updated description", false, null,
                        false, null, false, null, false, null, false, null
                )),
                Arguments.of("priority", new TaskUpdateCommand(
                        0L,
                        false, null, false, null, false, null,
                        true, TaskPriority.HIGH, false, null, false, null, false, null
                )),
                Arguments.of("dueDate", new TaskUpdateCommand(
                        0L,
                        false, null, false, null, false, null,
                        false, null, true, LocalDate.of(2026, 12, 1),
                        false, null, false, null
                )),
                Arguments.of("position", new TaskUpdateCommand(
                        0L,
                        false, null, false, null, false, null,
                        false, null, false, null, true, 8, false, null
                ))
        );
    }
}

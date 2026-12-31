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
import com.teamos.task.exception.TaskVersionConflictException;
import com.teamos.task.repository.TaskRepository;
import com.teamos.user.entity.User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@Validated
public class TaskService {

    private final TaskRepository taskRepository;
    private final ProjectRepository projectRepository;
    private final MembershipAuthorizationService authorizationService;
    private final MembershipService membershipService;
    private final ActivityService activityService;
    private final NotificationService notificationService;
    private final CurrentUserProvider currentUserProvider;

    public TaskService(
            TaskRepository taskRepository,
            ProjectRepository projectRepository,
            MembershipAuthorizationService authorizationService,
            MembershipService membershipService,
            ActivityService activityService,
            NotificationService notificationService,
            CurrentUserProvider currentUserProvider
    ) {
        this.taskRepository = taskRepository;
        this.projectRepository = projectRepository;
        this.authorizationService = authorizationService;
        this.membershipService = membershipService;
        this.activityService = activityService;
        this.notificationService = notificationService;
        this.currentUserProvider = currentUserProvider;
    }

    @Transactional(readOnly = true)
    public List<Task> findAllByProjectId(
            UUID organizationId,
            UUID workspaceId,
            UUID projectId
    ) {
        authorizationService.requirePermission(organizationId, OrganizationPermission.READ_RESOURCES);
        requireProject(organizationId, workspaceId, projectId);
        return taskRepository
                .findAllByProjectIdAndProjectWorkspaceIdAndProjectWorkspaceOrganizationIdOrderByPositionAscIdAsc(
                projectId,
                workspaceId,
                organizationId
        );
    }

    @Transactional(readOnly = true)
    public Task findById(
            UUID organizationId,
            UUID workspaceId,
            UUID projectId,
            UUID taskId
    ) {
        authorizationService.requirePermission(organizationId, OrganizationPermission.READ_RESOURCES);
        requireProject(organizationId, workspaceId, projectId);
        return findScopedTask(organizationId, workspaceId, projectId, taskId);
    }

    @Transactional
    public Task create(
            UUID organizationId,
            UUID workspaceId,
            UUID projectId,
            @NotBlank @Size(max = 200) String title,
            @Size(max = 10_000) String description,
            @NotNull TaskPriority priority,
            LocalDate dueDate,
            @NotNull @PositiveOrZero Integer position,
            UUID assigneeId
    ) {
        authorizationService.requirePermission(organizationId, OrganizationPermission.MANAGE_RESOURCES);
        Project project = requireProject(organizationId, workspaceId, projectId);
        User assignee = resolveAssignee(organizationId, assigneeId);
        Task task = taskRepository.saveAndFlush(Task.create(
                project,
                title.strip(),
                description,
                priority,
                dueDate,
                position,
                assignee
        ));
        activityService.recordEvent(
                organizationId,
                ActivityEventType.TASK_CREATED,
                ActivityResourceType.TASK,
                task.getId(),
                null
        );
        if (assignee != null) {
            activityService.recordEvent(
                    organizationId,
                    ActivityEventType.TASK_ASSIGNED,
                    ActivityResourceType.TASK,
                    task.getId(),
                    ActivityMetadata.assigned(assignee.getId())
            );
            notifyAssignee(
                    organizationId,
                    task.getId(),
                    assignee.getId(),
                    NotificationType.TASK_ASSIGNED
            );
        }
        return task;
    }

    @Transactional
    public Task update(
            UUID organizationId,
            UUID workspaceId,
            UUID projectId,
            UUID taskId,
            @Valid TaskUpdateCommand update
    ) {
        authorizationService.requirePermission(organizationId, OrganizationPermission.READ_RESOURCES);
        requireProject(organizationId, workspaceId, projectId);
        Task task = findScopedTask(organizationId, workspaceId, projectId, taskId);

        // Validate client-supplied expected version against current entity version
        if (task.getVersion() != update.expectedVersion()) {
            throw new TaskVersionConflictException(update.expectedVersion(), task.getVersion());
        }

        User assignee = null;
        if (update.assigneeProvided()) {
            authorizationService.requirePermission(
                    organizationId,
                    OrganizationPermission.MANAGE_RESOURCES
            );
            assignee = resolveAssignee(organizationId, update.assigneeId());
        } else {
            authorizationService.requirePermission(
                    organizationId,
                    OrganizationPermission.COLLABORATE_ON_TASKS
            );
        }

        String oldTitle = task.getTitle();
        String oldDescription = task.getDescription();
        TaskStatus oldStatus = task.getStatus();
        TaskPriority oldPriority = task.getPriority();
        LocalDate oldDueDate = task.getDueDate();
        Integer oldPosition = task.getPosition();
        User oldAssignee = task.getAssignee();
        UUID oldAssigneeId = oldAssignee == null ? null : oldAssignee.getId();

        String newTitle = update.titleProvided() ? update.title().strip() : oldTitle;
        String newDescription = update.descriptionProvided() ? update.description() : oldDescription;
        TaskStatus newStatus = update.statusProvided() ? update.status() : oldStatus;
        TaskPriority newPriority = update.priorityProvided() ? update.priority() : oldPriority;
        LocalDate newDueDate = update.dueDateProvided() ? update.dueDate() : oldDueDate;
        Integer newPosition = update.positionProvided() ? update.position() : oldPosition;
        UUID newAssigneeId = update.assigneeProvided()
                ? (assignee == null ? null : assignee.getId())
                : oldAssigneeId;

        List<String> changedFields = new ArrayList<>(5);
        if (!Objects.equals(oldTitle, newTitle)) {
            changedFields.add("title");
        }
        if (!Objects.equals(oldDescription, newDescription)) {
            changedFields.add("description");
        }
        if (!Objects.equals(oldPriority, newPriority)) {
            changedFields.add("priority");
        }
        if (!Objects.equals(oldDueDate, newDueDate)) {
            changedFields.add("dueDate");
        }
        if (!Objects.equals(oldPosition, newPosition)) {
            changedFields.add("position");
        }

        task.updateCollaborativeFields(
                newTitle,
                newDescription,
                newStatus,
                newPriority,
                newDueDate,
                newPosition
        );
        if (update.assigneeProvided()) {
            task.assignTo(assignee);
        }

        if (!changedFields.isEmpty()) {
            activityService.recordEvent(
                    organizationId,
                    ActivityEventType.TASK_UPDATED,
                    ActivityResourceType.TASK,
                    task.getId(),
                    ActivityMetadata.changedFields(changedFields)
            );
        }
        if (!Objects.equals(oldStatus, newStatus)) {
            activityService.recordEvent(
                    organizationId,
                    ActivityEventType.TASK_STATUS_CHANGED,
                    ActivityResourceType.TASK,
                    task.getId(),
                    ActivityMetadata.statusChange(oldStatus.name(), newStatus.name())
            );
        }
        if (!Objects.equals(oldAssigneeId, newAssigneeId)) {
            ActivityEventType assignmentEventType;
            ActivityMetadata assignmentMetadata;
            if (oldAssigneeId == null) {
                assignmentEventType = ActivityEventType.TASK_ASSIGNED;
                assignmentMetadata = ActivityMetadata.assigned(newAssigneeId);
            } else if (newAssigneeId == null) {
                assignmentEventType = ActivityEventType.TASK_UNASSIGNED;
                assignmentMetadata = ActivityMetadata.unassigned(oldAssigneeId);
            } else {
                assignmentEventType = ActivityEventType.TASK_REASSIGNED;
                assignmentMetadata = ActivityMetadata.reassigned(oldAssigneeId, newAssigneeId);
            }
            activityService.recordEvent(
                    organizationId,
                    assignmentEventType,
                    ActivityResourceType.TASK,
                    task.getId(),
                    assignmentMetadata
            );
            if (newAssigneeId != null) {
                notifyAssignee(
                        organizationId,
                        task.getId(),
                        newAssigneeId,
                        oldAssigneeId == null
                                ? NotificationType.TASK_ASSIGNED
                                : NotificationType.TASK_REASSIGNED
                );
            }
        }
        return task;
    }

    private void notifyAssignee(
            UUID organizationId,
            UUID taskId,
            UUID recipientUserId,
            NotificationType notificationType
    ) {
        if (!recipientUserId.equals(currentUserProvider.getCurrentUserId())) {
            notificationService.createNotification(
                    organizationId,
                    taskId,
                    recipientUserId,
                    notificationType
            );
        }
    }

    private Project requireProject(UUID organizationId, UUID workspaceId, UUID projectId) {
        return projectRepository.findByIdAndWorkspaceIdAndWorkspaceOrganizationId(
                        projectId,
                        workspaceId,
                        organizationId
                )
                .orElseThrow(TenantResourceNotFoundException::new);
    }

    private Task findScopedTask(
            UUID organizationId,
            UUID workspaceId,
            UUID projectId,
            UUID taskId
    ) {
        return taskRepository
                .findByIdAndProjectIdAndProjectWorkspaceIdAndProjectWorkspaceOrganizationId(
                        taskId,
                        projectId,
                        workspaceId,
                        organizationId
                )
                .orElseThrow(TenantResourceNotFoundException::new);
    }

    private User resolveAssignee(UUID organizationId, UUID assigneeId) {
        return assigneeId == null
                ? null
                : membershipService.requireActiveMembershipForUser(assigneeId, organizationId);
    }
}

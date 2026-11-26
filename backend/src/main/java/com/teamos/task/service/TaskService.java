package com.teamos.task.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.membership.service.MembershipService;
import com.teamos.membership.service.OrganizationPermission;
import com.teamos.project.entity.Project;
import com.teamos.project.repository.ProjectRepository;
import com.teamos.task.entity.Task;
import com.teamos.task.entity.TaskPriority;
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
import java.util.List;
import java.util.UUID;

@Service
@Validated
public class TaskService {

    private final TaskRepository taskRepository;
    private final ProjectRepository projectRepository;
    private final MembershipAuthorizationService authorizationService;
    private final MembershipService membershipService;

    public TaskService(
            TaskRepository taskRepository,
            ProjectRepository projectRepository,
            MembershipAuthorizationService authorizationService,
            MembershipService membershipService
    ) {
        this.taskRepository = taskRepository;
        this.projectRepository = projectRepository;
        this.authorizationService = authorizationService;
        this.membershipService = membershipService;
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
        return taskRepository.saveAndFlush(Task.create(
                project,
                title.strip(),
                description,
                priority,
                dueDate,
                position,
                assignee
        ));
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

        task.updateCollaborativeFields(
                update.titleProvided() ? update.title().strip() : task.getTitle(),
                update.descriptionProvided() ? update.description() : task.getDescription(),
                update.statusProvided() ? update.status() : task.getStatus(),
                update.priorityProvided() ? update.priority() : task.getPriority(),
                update.dueDateProvided() ? update.dueDate() : task.getDueDate(),
                update.positionProvided() ? update.position() : task.getPosition()
        );
        if (update.assigneeProvided()) {
            task.assignTo(assignee);
        }
        return task;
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

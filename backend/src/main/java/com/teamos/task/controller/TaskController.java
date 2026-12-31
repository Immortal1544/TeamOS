package com.teamos.task.controller;

import com.teamos.task.dto.CreateTaskRequest;
import com.teamos.task.dto.TaskResponse;
import com.teamos.task.dto.UpdateTaskRequest;
import com.teamos.task.entity.Task;
import com.teamos.task.service.TaskService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping(
        "/api/v1/organizations/{organizationId}/workspaces/{workspaceId}"
                + "/projects/{projectId}/tasks"
)
public class TaskController {

    private final TaskService taskService;

    public TaskController(TaskService taskService) {
        this.taskService = taskService;
    }

    @PostMapping
    public ResponseEntity<TaskResponse> create(
            @PathVariable UUID organizationId,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @Valid @RequestBody CreateTaskRequest request
    ) {
        Task task = taskService.create(
                organizationId,
                workspaceId,
                projectId,
                request.title(),
                request.description(),
                request.priority(),
                request.dueDate(),
                request.position(),
                request.assigneeId()
        );
        return ResponseEntity.created(URI.create(
                        taskPath(organizationId, workspaceId, projectId)
                                + "/" + task.getId()
                ))
                .body(toResponse(organizationId, workspaceId, projectId, task));
    }

    @GetMapping
    public List<TaskResponse> findAll(
            @PathVariable UUID organizationId,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId
    ) {
        return taskService.findAllByProjectId(organizationId, workspaceId, projectId).stream()
                .map(task -> toResponse(organizationId, workspaceId, projectId, task))
                .toList();
    }

    @GetMapping("/{taskId}")
    public TaskResponse findById(
            @PathVariable UUID organizationId,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID taskId
    ) {
        return toResponse(
                organizationId,
                workspaceId,
                projectId,
                taskService.findById(organizationId, workspaceId, projectId, taskId)
        );
    }

    @PatchMapping("/{taskId}")
    public TaskResponse update(
            @PathVariable UUID organizationId,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID taskId,
            @Valid @RequestBody UpdateTaskRequest request
    ) {
        return toResponse(
                organizationId,
                workspaceId,
                projectId,
                taskService.update(
                        organizationId,
                        workspaceId,
                        projectId,
                        taskId,
                        request.toCommand()
                )
        );
    }

    private static String taskPath(UUID organizationId, UUID workspaceId, UUID projectId) {
        return "/api/v1/organizations/" + organizationId
                + "/workspaces/" + workspaceId
                + "/projects/" + projectId
                + "/tasks";
    }

    private static TaskResponse toResponse(
            UUID organizationId,
            UUID workspaceId,
            UUID projectId,
            Task task
    ) {
        return new TaskResponse(
                task.getId(),
                task.getVersion(),
                organizationId,
                workspaceId,
                projectId,
                task.getAssignee() == null ? null : task.getAssignee().getId(),
                task.getTitle(),
                task.getDescription(),
                task.getStatus(),
                task.getPriority(),
                task.getDueDate(),
                task.getPosition(),
                task.getCompletedAt(),
                task.getCreatedAt(),
                task.getUpdatedAt()
        );
    }
}

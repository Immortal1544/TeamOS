package com.teamos.project.controller;

import com.teamos.project.dto.CreateProjectRequest;
import com.teamos.project.dto.ProjectResponse;
import com.teamos.project.dto.UpdateProjectRequest;
import com.teamos.project.entity.Project;
import com.teamos.project.service.ProjectService;
import com.teamos.project.service.ProjectUpdateCommand;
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
@RequestMapping("/api/v1/organizations/{organizationId}/workspaces/{workspaceId}/projects")
public class ProjectController {

    private final ProjectService projectService;

    public ProjectController(ProjectService projectService) {
        this.projectService = projectService;
    }

    @PostMapping
    public ResponseEntity<ProjectResponse> create(
            @PathVariable UUID organizationId,
            @PathVariable UUID workspaceId,
            @Valid @RequestBody CreateProjectRequest request
    ) {
        Project project = projectService.create(
                organizationId,
                workspaceId,
                request.name(),
                request.description()
        );
        ProjectResponse response = toResponse(organizationId, workspaceId, project);
        return ResponseEntity.created(URI.create(
                        "/api/v1/organizations/" + organizationId
                                + "/workspaces/" + workspaceId
                                + "/projects/" + project.getId()
                ))
                .body(response);
    }

    @GetMapping
    public List<ProjectResponse> findAll(
            @PathVariable UUID organizationId,
            @PathVariable UUID workspaceId
    ) {
        return projectService.findAllByWorkspaceId(organizationId, workspaceId).stream()
                .map(project -> toResponse(organizationId, workspaceId, project))
                .toList();
    }

    @GetMapping("/{projectId}")
    public ProjectResponse findById(
            @PathVariable UUID organizationId,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId
    ) {
        return toResponse(
                organizationId,
                workspaceId,
                projectService.findById(organizationId, workspaceId, projectId)
        );
    }

    @PatchMapping("/{projectId}")
    public ProjectResponse update(
            @PathVariable UUID organizationId,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @Valid @RequestBody UpdateProjectRequest request
    ) {
        ProjectUpdateCommand command = new ProjectUpdateCommand(
                request.isNameProvided(),
                request.getName(),
                request.isDescriptionProvided(),
                request.getDescription()
        );
        return toResponse(
                organizationId,
                workspaceId,
                projectService.updateDetails(
                        organizationId,
                        workspaceId,
                        projectId,
                        command
                )
        );
    }

    private static ProjectResponse toResponse(
            UUID organizationId,
            UUID workspaceId,
            Project project
    ) {
        return new ProjectResponse(
                project.getId(),
                organizationId,
                workspaceId,
                project.getName(),
                project.getDescription(),
                project.getCreatedAt(),
                project.getUpdatedAt()
        );
    }
}

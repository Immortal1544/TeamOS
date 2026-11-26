package com.teamos.workspace.controller;

import com.teamos.workspace.dto.CreateWorkspaceRequest;
import com.teamos.workspace.dto.RenameWorkspaceRequest;
import com.teamos.workspace.dto.WorkspaceResponse;
import com.teamos.workspace.entity.Workspace;
import com.teamos.workspace.service.WorkspaceService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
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
@RequestMapping("/api/v1/organizations/{organizationId}/workspaces")
public class WorkspaceController {

    private final WorkspaceService workspaceService;

    public WorkspaceController(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @PostMapping
    public ResponseEntity<WorkspaceResponse> create(
            @PathVariable UUID organizationId,
            @Valid @RequestBody CreateWorkspaceRequest request
    ) {
        Workspace workspace = workspaceService.create(organizationId, request.name());
        WorkspaceResponse response = toResponse(organizationId, workspace);
        return ResponseEntity.created(URI.create(
                        "/api/v1/organizations/" + organizationId + "/workspaces/" + workspace.getId()
                ))
                .body(response);
    }

    @GetMapping
    public List<WorkspaceResponse> findAll(@PathVariable UUID organizationId) {
        return workspaceService.findAllByOrganizationId(organizationId).stream()
                .map(workspace -> toResponse(organizationId, workspace))
                .toList();
    }

    @GetMapping("/{workspaceId}")
    public WorkspaceResponse findById(
            @PathVariable UUID organizationId,
            @PathVariable UUID workspaceId
    ) {
        return toResponse(
                organizationId,
                workspaceService.findById(organizationId, workspaceId)
        );
    }

    @PatchMapping("/{workspaceId}")
    public WorkspaceResponse rename(
            @PathVariable UUID organizationId,
            @PathVariable UUID workspaceId,
            @Valid @RequestBody RenameWorkspaceRequest request
    ) {
        return toResponse(
                organizationId,
                workspaceService.rename(organizationId, workspaceId, request.name())
        );
    }

    private static WorkspaceResponse toResponse(UUID organizationId, Workspace workspace) {
        return new WorkspaceResponse(
                workspace.getId(),
                organizationId,
                workspace.getName(),
                workspace.getCreatedAt(),
                workspace.getUpdatedAt()
        );
    }
}

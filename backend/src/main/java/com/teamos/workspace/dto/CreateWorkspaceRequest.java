package com.teamos.workspace.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateWorkspaceRequest(
        @NotBlank @Size(max = 150) String name
) {

    public CreateWorkspaceRequest {
        name = name == null ? null : name.strip();
    }
}

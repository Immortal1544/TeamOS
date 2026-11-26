package com.teamos.workspace.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RenameWorkspaceRequest(
        @NotBlank @Size(max = 150) String name
) {

    public RenameWorkspaceRequest {
        name = name == null ? null : name.strip();
    }
}

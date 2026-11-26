package com.teamos.project.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateProjectRequest(
        @NotBlank @Size(max = 150) String name,
        @Size(max = 10_000) String description
) {

    public CreateProjectRequest {
        name = name == null ? null : name.strip();
    }
}

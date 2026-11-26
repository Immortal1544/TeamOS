package com.teamos.task.dto;

import com.teamos.task.entity.TaskPriority;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.UUID;

public record CreateTaskRequest(
        @NotBlank @Size(max = 200) String title,
        @Size(max = 10_000) String description,
        TaskPriority priority,
        LocalDate dueDate,
        @NotNull @PositiveOrZero Integer position,
        UUID assigneeId
) {

    public CreateTaskRequest {
        title = title == null ? null : title.strip();
        priority = priority == null ? TaskPriority.MEDIUM : priority;
    }
}

package com.teamos.task.dto;

import com.teamos.task.entity.TaskPriority;
import com.teamos.task.entity.TaskStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record TaskResponse(
        UUID id,
        long version,
        UUID organizationId,
        UUID workspaceId,
        UUID projectId,
        UUID assigneeId,
        String title,
        String description,
        TaskStatus status,
        TaskPriority priority,
        LocalDate dueDate,
        Integer position,
        Instant completedAt,
        Instant createdAt,
        Instant updatedAt
) {
}

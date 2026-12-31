package com.teamos.task.service;

import com.teamos.task.entity.TaskPriority;
import com.teamos.task.entity.TaskStatus;
import jakarta.validation.constraints.AssertTrue;

import java.time.LocalDate;
import java.util.UUID;

public record TaskUpdateCommand(
        long expectedVersion,
        boolean titleProvided,
        String title,
        boolean descriptionProvided,
        String description,
        boolean statusProvided,
        TaskStatus status,
        boolean priorityProvided,
        TaskPriority priority,
        boolean dueDateProvided,
        LocalDate dueDate,
        boolean positionProvided,
        Integer position,
        boolean assigneeProvided,
        UUID assigneeId
) {

    @AssertTrue(message = "At least one task field must be provided")
    public boolean hasChanges() {
        return titleProvided
                || descriptionProvided
                || statusProvided
                || priorityProvided
                || dueDateProvided
                || positionProvided
                || assigneeProvided;
    }

    @AssertTrue(message = "Task fields contain invalid values")
    public boolean hasValidValues() {
        return (!titleProvided
                || title != null && !title.isBlank() && title.strip().length() <= 200)
                && (!descriptionProvided
                || description == null || description.length() <= 10_000)
                && (!statusProvided || status != null)
                && (!priorityProvided || priority != null)
                && (!positionProvided || position != null && position >= 0);
    }
}

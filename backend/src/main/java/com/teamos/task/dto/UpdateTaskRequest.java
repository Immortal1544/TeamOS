package com.teamos.task.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.teamos.task.entity.TaskPriority;
import com.teamos.task.entity.TaskStatus;
import com.teamos.task.service.TaskUpdateCommand;
import jakarta.validation.constraints.AssertTrue;

import java.time.LocalDate;
import java.util.UUID;

public final class UpdateTaskRequest {

    private Long expectedVersion;
    private boolean titleProvided;
    private String title;
    private boolean descriptionProvided;
    private String description;
    private boolean statusProvided;
    private TaskStatus status;
    private boolean priorityProvided;
    private TaskPriority priority;
    private boolean dueDateProvided;
    private LocalDate dueDate;
    private boolean positionProvided;
    private Integer position;
    private boolean assigneeProvided;
    private UUID assigneeId;

    @JsonSetter("expectedVersion")
    public void setExpectedVersion(Long expectedVersion) {
        this.expectedVersion = expectedVersion;
    }

    @JsonSetter("title")
    public void setTitle(String title) {
        this.titleProvided = true;
        this.title = title == null ? null : title.strip();
    }

    @JsonSetter("description")
    public void setDescription(String description) {
        this.descriptionProvided = true;
        this.description = description;
    }

    @JsonSetter("status")
    public void setStatus(TaskStatus status) {
        this.statusProvided = true;
        this.status = status;
    }

    @JsonSetter("priority")
    public void setPriority(TaskPriority priority) {
        this.priorityProvided = true;
        this.priority = priority;
    }

    @JsonSetter("dueDate")
    public void setDueDate(LocalDate dueDate) {
        this.dueDateProvided = true;
        this.dueDate = dueDate;
    }

    @JsonSetter("position")
    public void setPosition(Integer position) {
        this.positionProvided = true;
        this.position = position;
    }

    @JsonSetter("assigneeId")
    public void setAssigneeId(UUID assigneeId) {
        this.assigneeProvided = true;
        this.assigneeId = assigneeId;
    }

    @JsonIgnore
    @AssertTrue(message = "Task fields contain invalid values")
    public boolean isUpdateValid() {
        return expectedVersion != null
                && expectedVersion >= 0
                && hasChanges()
                && (!titleProvided
                || title != null && !title.isBlank() && title.length() <= 200)
                && (!descriptionProvided
                || description == null || description.length() <= 10_000)
                && (!statusProvided || status != null)
                && (!priorityProvided || priority != null)
                && (!positionProvided || position != null && position >= 0);
    }

    @JsonIgnore
    public boolean isAssigneeProvided() {
        return assigneeProvided;
    }

    public TaskUpdateCommand toCommand() {
        return new TaskUpdateCommand(
                expectedVersion,
                titleProvided,
                title,
                descriptionProvided,
                description,
                statusProvided,
                status,
                priorityProvided,
                priority,
                dueDateProvided,
                dueDate,
                positionProvided,
                position,
                assigneeProvided,
                assigneeId
        );
    }

    private boolean hasChanges() {
        return titleProvided
                || descriptionProvided
                || statusProvided
                || priorityProvided
                || dueDateProvided
                || positionProvided
                || assigneeProvided;
    }
}

package com.teamos.task.entity;

import com.teamos.common.entity.AuditableEntity;
import com.teamos.project.entity.Project;
import com.teamos.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "tasks")
public class Task extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false)
    private UUID id;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", nullable = false)
    private Project project;

    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "assignee_id", nullable = true)
    private User assignee;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Column(name = "description", nullable = true)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private TaskStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority", nullable = false, length = 20)
    private TaskPriority priority;

    @Column(name = "due_date", nullable = true)
    private LocalDate dueDate;

    @Column(name = "position", nullable = false)
    private Integer position;

    @Column(name = "completed_at", nullable = true)
    private Instant completedAt;

    protected Task() {
    }

    public static Task create(
            Project project,
            String title,
            String description,
            TaskPriority priority,
            LocalDate dueDate,
            Integer position,
            User assignee
    ) {
        Task task = new Task();
        task.project = Objects.requireNonNull(project, "Project must not be null");
        task.title = Objects.requireNonNull(title, "Task title must not be null");
        task.description = description;
        task.status = TaskStatus.TODO;
        task.priority = Objects.requireNonNull(priority, "Task priority must not be null");
        task.dueDate = dueDate;
        task.position = Objects.requireNonNull(position, "Task position must not be null");
        task.assignee = assignee;
        return task;
    }

    public UUID getId() {
        return id;
    }

    public long getVersion() {
        return version;
    }

    public Project getProject() {
        return project;
    }

    public User getAssignee() {
        return assignee;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public TaskStatus getStatus() {
        return status;
    }

    public TaskPriority getPriority() {
        return priority;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public Integer getPosition() {
        return position;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public void updateCollaborativeFields(
            String title,
            String description,
            TaskStatus status,
            TaskPriority priority,
            LocalDate dueDate,
            Integer position
    ) {
        TaskStatus previousStatus = this.status;
        this.title = title;
        this.description = description;
        this.status = status;
        this.priority = priority;
        this.dueDate = dueDate;
        this.position = position;
        if (status == TaskStatus.DONE && previousStatus != TaskStatus.DONE) {
            this.completedAt = Instant.now();
        } else if (status != TaskStatus.DONE) {
            this.completedAt = null;
        }
    }

    public void assignTo(User assignee) {
        this.assignee = assignee;
    }

}

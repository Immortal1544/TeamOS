package com.teamos.notification.entity;

import com.teamos.organization.entity.Organization;
import com.teamos.task.entity.Task;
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
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "notifications")
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "recipient_id", nullable = false, updatable = false)
    private User recipient;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false, updatable = false)
    private Organization organization;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "task_id", nullable = false, updatable = false)
    private Task task;

    @Enumerated(EnumType.STRING)
    @Column(name = "notification_type", nullable = false, length = 40, updatable = false)
    private NotificationType notificationType;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "read_at")
    private Instant readAt;

    protected Notification() {
    }

    public static Notification create(
            User recipient,
            Organization organization,
            Task task,
            NotificationType notificationType
    ) {
        Notification notification = new Notification();
        notification.recipient = Objects.requireNonNull(
                recipient,
                "Notification recipient must not be null"
        );
        notification.organization = Objects.requireNonNull(
                organization,
                "Notification organization must not be null"
        );
        notification.task = Objects.requireNonNull(task, "Notification task must not be null");
        notification.notificationType = Objects.requireNonNull(
                notificationType,
                "Notification type must not be null"
        );
        return notification;
    }

    public UUID getId() {
        return id;
    }

    public UUID getRecipientId() {
        return recipient.getId();
    }

    public UUID getOrganizationId() {
        return organization.getId();
    }

    public UUID getTaskId() {
        return task.getId();
    }

    public NotificationType getNotificationType() {
        return notificationType;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getReadAt() {
        return readAt;
    }

    public void markAsRead() {
        if (readAt == null) {
            readAt = Instant.now();
        }
    }

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}

package com.teamos.activity.entity;

import com.teamos.organization.entity.Organization;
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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "activity_events")
public class ActivityEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false, updatable = false)
    private Organization organization;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "actor_id", nullable = false, updatable = false)
    private User actor;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 40, updatable = false)
    private ActivityEventType eventType;

    @Enumerated(EnumType.STRING)
    @Column(name = "resource_type", nullable = false, length = 20, updatable = false)
    private ActivityResourceType resourceType;

    @Column(name = "resource_id", nullable = false, updatable = false)
    private UUID resourceId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "metadata", columnDefinition = "jsonb", updatable = false)
    private Map<String, Object> metadata;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ActivityEvent() {
    }

    public static ActivityEvent create(
            Organization organization,
            User actor,
            ActivityEventType eventType,
            ActivityResourceType resourceType,
            UUID resourceId,
            ActivityMetadata metadata
    ) {
        Objects.requireNonNull(organization, "Organization must not be null");
        Objects.requireNonNull(actor, "Actor must not be null");
        Objects.requireNonNull(resourceId, "Resource ID must not be null");
        ActivityMetadata.validateFor(eventType, resourceType, metadata);

        ActivityEvent event = new ActivityEvent();
        event.organization = organization;
        event.actor = actor;
        event.eventType = eventType;
        event.resourceType = resourceType;
        event.resourceId = resourceId;
        event.metadata = metadata == null ? null : metadata.values();
        return event;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrganizationId() {
        return organization.getId();
    }

    public UUID getActorId() {
        return actor.getId();
    }

    public ActivityEventType getEventType() {
        return eventType;
    }

    public ActivityResourceType getResourceType() {
        return resourceType;
    }

    public UUID getResourceId() {
        return resourceId;
    }

    public Map<String, Object> getMetadata() {
        if (metadata == null) {
            return null;
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        metadata.forEach((key, value) ->
                copy.put(key, value instanceof List<?> list ? List.copyOf(list) : value)
        );
        return Collections.unmodifiableMap(copy);
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}

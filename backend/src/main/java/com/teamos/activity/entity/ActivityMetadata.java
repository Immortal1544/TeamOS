package com.teamos.activity.entity;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class ActivityMetadata {

    private static final Set<String> PROJECT_FIELDS = Set.of("name", "description");
    private static final Set<String> TASK_FIELDS = Set.of(
            "title",
            "description",
            "priority",
            "dueDate",
            "position"
    );
    private static final Set<String> STATUS_VALUES = Set.of(
            "TODO",
            "IN_PROGRESS",
            "DONE",
            "CANCELLED"
    );

    private final Map<String, Object> values;

    private ActivityMetadata(Map<String, Object> values) {
        this.values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }

    public static ActivityMetadata changedFields(Collection<String> fields) {
        Objects.requireNonNull(fields, "Changed fields must not be null");
        if (fields.isEmpty()) {
            throw new IllegalArgumentException("Changed fields must not be empty");
        }

        LinkedHashSet<String> uniqueFields = new LinkedHashSet<>(fields);
        if (uniqueFields.size() != fields.size()
                || uniqueFields.stream().anyMatch(field ->
                !PROJECT_FIELDS.contains(field) && !TASK_FIELDS.contains(field))) {
            throw new IllegalArgumentException("Changed fields contain unsupported values");
        }

        return new ActivityMetadata(Map.of("changedFields", List.copyOf(uniqueFields)));
    }

    public static ActivityMetadata statusChange(String oldStatus, String newStatus) {
        if (oldStatus == null || newStatus == null
                || !STATUS_VALUES.contains(oldStatus) || !STATUS_VALUES.contains(newStatus)
                || oldStatus.equals(newStatus)) {
            throw new IllegalArgumentException("Status transition is invalid");
        }
        return new ActivityMetadata(Map.of("oldStatus", oldStatus, "newStatus", newStatus));
    }

    public static ActivityMetadata assigned(UUID newAssigneeId) {
        return new ActivityMetadata(Map.of(
                "newAssigneeId",
                Objects.requireNonNull(newAssigneeId, "New assignee ID must not be null").toString()
        ));
    }

    public static ActivityMetadata reassigned(UUID oldAssigneeId, UUID newAssigneeId) {
        Objects.requireNonNull(oldAssigneeId, "Old assignee ID must not be null");
        Objects.requireNonNull(newAssigneeId, "New assignee ID must not be null");
        if (oldAssigneeId.equals(newAssigneeId)) {
            throw new IllegalArgumentException("Assignee IDs must differ for reassignment");
        }
        return new ActivityMetadata(Map.of(
                "oldAssigneeId", oldAssigneeId.toString(),
                "newAssigneeId", newAssigneeId.toString()
        ));
    }

    public static ActivityMetadata unassigned(UUID oldAssigneeId) {
        return new ActivityMetadata(Map.of(
                "oldAssigneeId",
                Objects.requireNonNull(oldAssigneeId, "Old assignee ID must not be null").toString()
        ));
    }

    public Map<String, Object> values() {
        return values;
    }

    public static void validateFor(
            ActivityEventType eventType,
            ActivityResourceType resourceType,
            ActivityMetadata metadata
    ) {
        Objects.requireNonNull(eventType, "Event type must not be null");
        Objects.requireNonNull(resourceType, "Resource type must not be null");

        ActivityResourceType expectedResource = switch (eventType) {
            case PROJECT_CREATED, PROJECT_UPDATED -> ActivityResourceType.PROJECT;
            case TASK_CREATED, TASK_UPDATED, TASK_STATUS_CHANGED, TASK_ASSIGNED,
                    TASK_REASSIGNED, TASK_UNASSIGNED -> ActivityResourceType.TASK;
            case WORKSPACE_RENAMED -> ActivityResourceType.WORKSPACE;
        };
        if (resourceType != expectedResource) {
            throw new IllegalArgumentException("Event type does not match resource type");
        }

        Map<String, Object> values = metadata == null ? Map.of() : metadata.values;
        switch (eventType) {
            case PROJECT_CREATED, TASK_CREATED -> requireKeys(values);
            case PROJECT_UPDATED ->
                    validateChangedFields(values, PROJECT_FIELDS);
            case TASK_UPDATED ->
                    validateChangedFields(values, TASK_FIELDS);
            case TASK_STATUS_CHANGED -> validateStatusChange(values);
            case TASK_ASSIGNED -> validateAssigneeKeys(values, Set.of("newAssigneeId"));
            case TASK_REASSIGNED ->
                    validateAssigneeKeys(values, Set.of("oldAssigneeId", "newAssigneeId"));
            case TASK_UNASSIGNED -> validateAssigneeKeys(values, Set.of("oldAssigneeId"));
            case WORKSPACE_RENAMED ->
                    validateChangedFields(values, Set.of("name"));
        }
    }

    private static void validateChangedFields(
            Map<String, Object> values,
            Set<String> permittedFields
    ) {
        requireKeys(values, Set.of("changedFields"));
        Object rawFields = values.get("changedFields");
        if (!(rawFields instanceof List<?> fields)
                || fields.isEmpty()
                || fields.stream().anyMatch(field ->
                !(field instanceof String value) || !permittedFields.contains(value))) {
            throw new IllegalArgumentException("Changed fields metadata is invalid");
        }
    }

    private static void validateStatusChange(Map<String, Object> values) {
        requireKeys(values, Set.of("oldStatus", "newStatus"));
        Object oldStatus = values.get("oldStatus");
        Object newStatus = values.get("newStatus");
        if (!(oldStatus instanceof String oldValue)
                || !(newStatus instanceof String newValue)
                || !STATUS_VALUES.contains(oldValue)
                || !STATUS_VALUES.contains(newValue)
                || oldValue.equals(newValue)) {
            throw new IllegalArgumentException("Status transition metadata is invalid");
        }
    }

    private static void validateAssigneeKeys(Map<String, Object> values, Set<String> keys) {
        requireKeys(values, keys);
        for (String key : keys) {
            Object value = values.get(key);
            if (!(value instanceof String id)) {
                throw new IllegalArgumentException("Assignee metadata is invalid");
            }
            try {
                UUID.fromString(id);
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("Assignee metadata is invalid", exception);
            }
        }
        if (keys.size() == 2
                && values.get("oldAssigneeId").equals(values.get("newAssigneeId"))) {
            throw new IllegalArgumentException("Assignee metadata does not represent a change");
        }
    }

    private static void requireKeys(Map<String, Object> values) {
        if (!values.isEmpty()) {
            throw new IllegalArgumentException("This event does not accept metadata");
        }
    }

    private static void requireKeys(Map<String, Object> values, Set<String> expected) {
        if (!values.keySet().equals(expected)) {
            throw new IllegalArgumentException("Activity metadata contains unsupported fields");
        }
    }
}

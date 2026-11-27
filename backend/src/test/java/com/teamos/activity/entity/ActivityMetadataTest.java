package com.teamos.activity.entity;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ActivityMetadataTest {

    @Test
    void acceptsOnlyAllowlistedFieldsForTheMatchingEvent() {
        ActivityMetadata metadata = ActivityMetadata.changedFields(List.of("name", "description"));

        assertDoesNotThrow(() ->
                ActivityMetadata.validateFor(
                        ActivityEventType.PROJECT_UPDATED,
                        ActivityResourceType.PROJECT,
                        metadata
                )
        );
        assertThrows(IllegalArgumentException.class, () ->
                ActivityMetadata.validateFor(
                        ActivityEventType.TASK_UPDATED,
                        ActivityResourceType.TASK,
                        metadata
                )
        );
        assertThrows(IllegalArgumentException.class, () ->
                ActivityMetadata.changedFields(List.of("passwordHash"))
        );
    }

    @Test
    void validatesStatusAndAssigneeChanges() {
        assertDoesNotThrow(() ->
                ActivityMetadata.validateFor(
                        ActivityEventType.TASK_STATUS_CHANGED,
                        ActivityResourceType.TASK,
                        ActivityMetadata.statusChange("TODO", "DONE")
                )
        );
        assertThrows(IllegalArgumentException.class, () ->
                ActivityMetadata.statusChange("TODO", "TODO")
        );
        assertThrows(IllegalArgumentException.class, () ->
                ActivityMetadata.statusChange(null, "DONE")
        );
        assertThrows(IllegalArgumentException.class, () ->
                ActivityMetadata.validateFor(
                        ActivityEventType.TASK_ASSIGNED,
                        ActivityResourceType.TASK,
                        ActivityMetadata.reassigned(UUID.randomUUID(), UUID.randomUUID())
                )
        );
    }

    @Test
    void rejectsResourceAndEventTypeMismatches() {
        assertThrows(IllegalArgumentException.class, () ->
                ActivityMetadata.validateFor(
                        ActivityEventType.PROJECT_CREATED,
                        ActivityResourceType.TASK,
                        null
                )
        );
    }
}

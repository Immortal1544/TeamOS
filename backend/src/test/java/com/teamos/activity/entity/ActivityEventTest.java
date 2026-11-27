package com.teamos.activity.entity;

import com.teamos.organization.entity.Organization;
import com.teamos.user.entity.User;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ActivityEventTest {

    @Test
    void eventHasNoOrdinaryMutationMethodsOrUpdatedTimestamp() {
        assertFalse(List.of(ActivityEvent.class.getDeclaredFields()).stream()
                .anyMatch(field -> field.getName().equals("updatedAt")));
        assertFalse(List.of(ActivityEvent.class.getMethods()).stream()
                .map(Method::getName)
                .anyMatch(methodName -> methodName.startsWith("set")));
    }

    @Test
    void metadataIsDefensivelyImmutable() {
        Organization organization = mock(Organization.class);
        User actor = mock(User.class);
        when(organization.getId()).thenReturn(UUID.randomUUID());
        when(actor.getId()).thenReturn(UUID.randomUUID());
        ActivityEvent event = ActivityEvent.create(
                organization,
                actor,
                ActivityEventType.PROJECT_UPDATED,
                ActivityResourceType.PROJECT,
                UUID.randomUUID(),
                ActivityMetadata.changedFields(List.of("name"))
        );

        assertThrows(UnsupportedOperationException.class, () ->
                event.getMetadata().put("email", "someone@example.com")
        );
        List<?> changedFields = (List<?>) event.getMetadata().get("changedFields");
        assertThrows(UnsupportedOperationException.class, changedFields::clear);
    }
}

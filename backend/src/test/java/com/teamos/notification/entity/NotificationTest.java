package com.teamos.notification.entity;

import com.teamos.organization.entity.Organization;
import com.teamos.task.entity.Task;
import com.teamos.user.entity.User;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationTest {

    @Test
    void notificationStoresRecipientOrganizationTaskAndType() {
        UUID recipientId = UUID.randomUUID();
        UUID organizationId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        User recipient = mock(User.class);
        Organization organization = mock(Organization.class);
        Task task = mock(Task.class);
        when(recipient.getId()).thenReturn(recipientId);
        when(organization.getId()).thenReturn(organizationId);
        when(task.getId()).thenReturn(taskId);

        Notification notification = Notification.create(
                recipient,
                organization,
                task,
                NotificationType.TASK_ASSIGNED
        );

        assertEquals(recipientId, notification.getRecipientId());
        assertEquals(organizationId, notification.getOrganizationId());
        assertEquals(taskId, notification.getTaskId());
        assertEquals(NotificationType.TASK_ASSIGNED, notification.getNotificationType());
        assertNull(notification.getReadAt());
    }

    @Test
    void notificationRequiresItsAssociationsAndType() {
        User recipient = mock(User.class);
        Organization organization = mock(Organization.class);
        Task task = mock(Task.class);

        assertThrows(NullPointerException.class, () ->
                Notification.create(null, organization, task, NotificationType.TASK_ASSIGNED)
        );
        assertThrows(NullPointerException.class, () ->
                Notification.create(recipient, null, task, NotificationType.TASK_ASSIGNED)
        );
        assertThrows(NullPointerException.class, () ->
                Notification.create(recipient, organization, null, NotificationType.TASK_ASSIGNED)
        );
        assertThrows(NullPointerException.class, () ->
                Notification.create(recipient, organization, task, null)
        );
    }

    @Test
    void notificationTypesAreLimitedToTaskAssignmentTransitions() {
        assertEquals(
                EnumSet.of(NotificationType.TASK_ASSIGNED, NotificationType.TASK_REASSIGNED),
                EnumSet.allOf(NotificationType.class)
        );
    }
}

package com.teamos.notification.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.membership.service.MembershipService;
import com.teamos.membership.service.OrganizationPermission;
import com.teamos.notification.dto.NotificationUnreadCountResponse;
import com.teamos.notification.entity.Notification;
import com.teamos.notification.entity.NotificationType;
import com.teamos.notification.repository.NotificationRepository;
import com.teamos.organization.entity.Organization;
import com.teamos.project.entity.Project;
import com.teamos.security.CurrentUserProvider;
import com.teamos.task.entity.Task;
import com.teamos.task.repository.TaskRepository;
import com.teamos.user.entity.User;
import com.teamos.workspace.entity.Workspace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private MembershipService membershipService;

    @Mock
    private TaskRepository taskRepository;

    @Mock
    private MembershipAuthorizationService authorizationService;

    @Mock
    private CurrentUserProvider currentUserProvider;

    @InjectMocks
    private NotificationService notificationService;

    @ParameterizedTest
    @EnumSource(NotificationType.class)
    void persistsEachSupportedTaskAssignmentNotification(NotificationType type) {
        UUID organizationId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();
        User recipient = mock(User.class);
        Task task = stubTaskInOrganization(taskId, organizationId);
        when(recipient.getId()).thenReturn(recipientId);
        when(membershipService.requireActiveMembershipForUser(recipientId, organizationId))
                .thenReturn(recipient);
        when(taskRepository.findById(taskId)).thenReturn(Optional.of(task));

        notificationService.createNotification(organizationId, taskId, recipientId, type);

        ArgumentCaptor<Notification> notificationCaptor =
                ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).save(notificationCaptor.capture());
        Notification notification = notificationCaptor.getValue();
        assertEquals(recipientId, notification.getRecipientId());
        assertEquals(organizationId, notification.getOrganizationId());
        assertEquals(taskId, notification.getTaskId());
        assertEquals(type, notification.getNotificationType());
    }

    @Test
    void rejectsNullRequiredArgumentsBeforeCallingDependencies() {
        UUID organizationId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();

        assertThrows(IllegalArgumentException.class, () ->
                notificationService.createNotification(
                        null,
                        taskId,
                        recipientId,
                        NotificationType.TASK_ASSIGNED
                )
        );
        assertThrows(IllegalArgumentException.class, () ->
                notificationService.createNotification(
                        organizationId,
                        null,
                        recipientId,
                        NotificationType.TASK_ASSIGNED
                )
        );
        assertThrows(IllegalArgumentException.class, () ->
                notificationService.createNotification(
                        organizationId,
                        taskId,
                        null,
                        NotificationType.TASK_ASSIGNED
                )
        );
        assertThrows(IllegalArgumentException.class, () ->
                notificationService.createNotification(
                        organizationId,
                        taskId,
                        recipientId,
                        null
                )
        );

        verifyNoInteractions(notificationRepository, membershipService, taskRepository);
    }

    @Test
    void doesNotPersistWhenRecipientMembershipIsInactiveOrMissing() {
        UUID organizationId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();
        when(membershipService.requireActiveMembershipForUser(recipientId, organizationId))
                .thenThrow(new TenantResourceNotFoundException());

        assertThrows(TenantResourceNotFoundException.class, () ->
                notificationService.createNotification(
                        organizationId,
                        taskId,
                        recipientId,
                        NotificationType.TASK_ASSIGNED
                )
        );

        verify(taskRepository, never()).findById(any());
        verify(notificationRepository, never()).save(any(Notification.class));
    }

    @Test
    void doesNotPersistWhenTaskBelongsToAnotherOrganization() {
        UUID organizationId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();
        User recipient = mock(User.class);
        Task task = mock(Task.class);
        Project project = mock(Project.class);
        Workspace workspace = mock(Workspace.class);
        Organization taskOrganization = mock(Organization.class);
        when(task.getProject()).thenReturn(project);
        when(project.getWorkspace()).thenReturn(workspace);
        when(workspace.getOrganization()).thenReturn(taskOrganization);
        when(taskOrganization.getId()).thenReturn(UUID.randomUUID());
        when(membershipService.requireActiveMembershipForUser(recipientId, organizationId))
                .thenReturn(recipient);
        when(taskRepository.findById(taskId)).thenReturn(Optional.of(task));

        assertThrows(TenantResourceNotFoundException.class, () ->
                notificationService.createNotification(
                        organizationId,
                        taskId,
                        recipientId,
                        NotificationType.TASK_ASSIGNED
                )
        );

        verify(notificationRepository, never()).save(any(Notification.class));
    }

    @Test
    void doesNotPersistWhenTaskDoesNotExist() {
        UUID organizationId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();
        User recipient = mock(User.class);
        when(membershipService.requireActiveMembershipForUser(recipientId, organizationId))
                .thenReturn(recipient);
        when(taskRepository.findById(taskId)).thenReturn(Optional.empty());

        assertThrows(TenantResourceNotFoundException.class, () ->
                notificationService.createNotification(
                        organizationId,
                        taskId,
                        recipientId,
                        NotificationType.TASK_ASSIGNED
                )
        );

        verify(notificationRepository, never()).save(any(Notification.class));
    }

    @Test
    void unreadCountUsesAuthenticatedUserAndScopedCountQuery() {
        UUID organizationId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();
        Membership membership = mock(Membership.class);
        User authorizedUser = mock(User.class);
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        )).thenReturn(membership);
        when(currentUserProvider.getCurrentUserId()).thenReturn(recipientId);
        when(membership.getUser()).thenReturn(authorizedUser);
        when(authorizedUser.getId()).thenReturn(recipientId);
        when(notificationRepository.countByRecipient_IdAndOrganization_IdAndReadAtIsNull(
                recipientId,
                organizationId
        )).thenReturn(5L);

        NotificationUnreadCountResponse response =
                notificationService.countCurrentUserUnreadNotifications(organizationId);

        assertEquals(5L, response.unreadCount());
        verify(authorizationService).requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        );
        verify(notificationRepository)
                .countByRecipient_IdAndOrganization_IdAndReadAtIsNull(
                        recipientId,
                        organizationId
                );
        verify(notificationRepository, never())
                .findAllByRecipient_IdAndOrganization_IdOrderByCreatedAtDescIdDesc(
                        any(),
                        any(),
                        any()
                );
    }

    @Test
    void unreadCountRejectsAuthenticatedUserMismatchBeforeQueryingRepository() {
        UUID organizationId = UUID.randomUUID();
        UUID authenticatedUserId = UUID.randomUUID();
        Membership membership = mock(Membership.class);
        User authorizedUser = mock(User.class);
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        )).thenReturn(membership);
        when(currentUserProvider.getCurrentUserId()).thenReturn(authenticatedUserId);
        when(membership.getUser()).thenReturn(authorizedUser);
        when(authorizedUser.getId()).thenReturn(UUID.randomUUID());

        assertThrows(IllegalStateException.class, () ->
                notificationService.countCurrentUserUnreadNotifications(organizationId)
        );

        verify(notificationRepository, never())
                .countByRecipient_IdAndOrganization_IdAndReadAtIsNull(any(), any());
    }

    private Task stubTaskInOrganization(UUID taskId, UUID organizationId) {
        Task task = mock(Task.class);
        Project project = mock(Project.class);
        Workspace workspace = mock(Workspace.class);
        Organization organization = mock(Organization.class);
        when(task.getId()).thenReturn(taskId);
        when(task.getProject()).thenReturn(project);
        when(project.getWorkspace()).thenReturn(workspace);
        when(workspace.getOrganization()).thenReturn(organization);
        when(organization.getId()).thenReturn(organizationId);
        return task;
    }
}

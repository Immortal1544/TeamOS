package com.teamos.notification.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.membership.service.MembershipService;
import com.teamos.membership.service.OrganizationPermission;
import com.teamos.notification.dto.NotificationMarkAllReadResponse;
import com.teamos.notification.dto.NotificationResponse;
import com.teamos.notification.dto.NotificationUnreadCountResponse;
import com.teamos.notification.entity.Notification;
import com.teamos.notification.entity.NotificationType;
import com.teamos.notification.event.NotificationCreatedEvent;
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
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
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

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private NotificationService notificationService;

    @ParameterizedTest
    @EnumSource(NotificationType.class)
    void persistsEachSupportedTaskAssignmentNotification(NotificationType type) {
        UUID organizationId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();
        UUID notificationId = UUID.randomUUID();
        User recipient = mock(User.class);
        Task task = stubTaskInOrganization(taskId, organizationId);
        when(recipient.getId()).thenReturn(recipientId);
        when(membershipService.requireActiveMembershipForUser(recipientId, organizationId))
                .thenReturn(recipient);
        when(taskRepository.findById(taskId)).thenReturn(Optional.of(task));
        when(notificationRepository.save(any(Notification.class))).thenAnswer(invocation -> {
            Notification notification = invocation.getArgument(0);
            ReflectionTestUtils.setField(notification, "id", notificationId);
            return notification;
        });

        notificationService.createNotification(organizationId, taskId, recipientId, type);

        ArgumentCaptor<Notification> notificationCaptor = ArgumentCaptor.forClass(Notification.class);
        InOrder persistenceAndEventOrder = inOrder(notificationRepository, eventPublisher);
        persistenceAndEventOrder.verify(notificationRepository).save(notificationCaptor.capture());
        persistenceAndEventOrder.verify(eventPublisher).publishEvent(
                new NotificationCreatedEvent(notificationId, organizationId, recipientId)
        );
        Notification notification = notificationCaptor.getValue();
        assertEquals(notificationId, notification.getId());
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

        verifyNoInteractions(notificationRepository, membershipService, taskRepository, eventPublisher);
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
        verifyNoInteractions(eventPublisher);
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
        verifyNoInteractions(eventPublisher);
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
        verifyNoInteractions(eventPublisher);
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

    @Test
    void markingNotificationAsReadRequiresOrganizationPermission() {
        UUID organizationId = UUID.randomUUID();
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        )).thenThrow(new AccessDeniedException("Access denied"));

        assertThrows(AccessDeniedException.class, () ->
                notificationService.markCurrentUserNotificationAsRead(
                        organizationId,
                        UUID.randomUUID()
                )
        );

        verifyNoInteractions(notificationRepository);
    }

    @Test
    void markingNotificationAsReadRejectsAuthenticatedUserMismatchBeforeQuerying() {
        UUID organizationId = UUID.randomUUID();
        UUID notificationId = UUID.randomUUID();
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
                notificationService.markCurrentUserNotificationAsRead(
                        organizationId,
                        notificationId
                )
        );

        verifyNoInteractions(notificationRepository);
    }

    @Test
    void markingUnreadNotificationUsesAtomicScopedUpdateAndReturnsItsResponse() {
        UUID organizationId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();
        UUID notificationId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-11-20T12:00:00Z");
        Instant readAt = Instant.parse("2026-11-21T12:00:00Z");
        authorize(organizationId, recipientId);
        Notification notification = stubNotification(
                notificationId,
                organizationId,
                taskId,
                createdAt,
                readAt
        );
        when(notificationRepository.markAsReadIfUnread(
                notificationId,
                recipientId,
                organizationId
        )).thenReturn(1);
        when(notificationRepository.findByIdAndRecipient_IdAndOrganization_Id(
                notificationId,
                recipientId,
                organizationId
        )).thenReturn(Optional.of(notification));

        NotificationResponse response = notificationService.markCurrentUserNotificationAsRead(
                organizationId,
                notificationId
        );

        InOrder repositoryOrder = inOrder(notificationRepository);
        repositoryOrder.verify(notificationRepository).markAsReadIfUnread(
                notificationId,
                recipientId,
                organizationId
        );
        repositoryOrder.verify(notificationRepository).findByIdAndRecipient_IdAndOrganization_Id(
                notificationId,
                recipientId,
                organizationId
        );
        assertEquals(notificationId, response.id());
        assertEquals(organizationId, response.organizationId());
        assertEquals(taskId, response.taskId());
        assertEquals(NotificationType.TASK_ASSIGNED, response.notificationType());
        assertEquals(createdAt, response.createdAt());
        assertEquals(readAt, response.readAt());
    }

    @Test
    void markingAlreadyReadNotificationPreservesItsOriginalTimestamp() {
        UUID organizationId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();
        UUID notificationId = UUID.randomUUID();
        Instant originalReadAt = Instant.parse("2026-11-20T12:00:00Z");
        authorize(organizationId, recipientId);
        Notification notification = stubNotification(
                notificationId,
                organizationId,
                UUID.randomUUID(),
                Instant.parse("2026-11-19T12:00:00Z"),
                originalReadAt
        );
        when(notificationRepository.markAsReadIfUnread(
                notificationId,
                recipientId,
                organizationId
        )).thenReturn(0);
        when(notificationRepository.findByIdAndRecipient_IdAndOrganization_Id(
                notificationId,
                recipientId,
                organizationId
        )).thenReturn(Optional.of(notification));

        NotificationResponse response = notificationService.markCurrentUserNotificationAsRead(
                organizationId,
                notificationId
        );

        verify(notificationRepository).markAsReadIfUnread(
                notificationId,
                recipientId,
                organizationId
        );
        assertEquals(originalReadAt, response.readAt());
    }

    @Test
    void markingMissingScopedNotificationThrowsNotFound() {
        UUID organizationId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();
        UUID notificationId = UUID.randomUUID();
        authorize(organizationId, recipientId);
        when(notificationRepository.markAsReadIfUnread(
                notificationId,
                recipientId,
                organizationId
        )).thenReturn(0);
        when(notificationRepository.findByIdAndRecipient_IdAndOrganization_Id(
                notificationId,
                recipientId,
                organizationId
        )).thenReturn(Optional.empty());

        assertThrows(TenantResourceNotFoundException.class, () ->
                notificationService.markCurrentUserNotificationAsRead(
                        organizationId,
                        notificationId
                )
        );
    }

    @Test
    void markAllReadRequiresOrganizationPermission() {
        UUID organizationId = UUID.randomUUID();
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        )).thenThrow(new AccessDeniedException("Access denied"));

        assertThrows(AccessDeniedException.class, () ->
                notificationService.markAllCurrentUserNotificationsAsRead(organizationId)
        );

        verifyNoInteractions(notificationRepository);
    }

    @Test
    void markAllReadRejectsAuthenticatedUserMismatchBeforeRepositoryAccess() {
        UUID organizationId = UUID.randomUUID();
        UUID authenticatedUserId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID authorizedUserId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        Membership membership = mock(Membership.class);
        User authorizedUser = mock(User.class);
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        )).thenReturn(membership);
        when(currentUserProvider.getCurrentUserId()).thenReturn(authenticatedUserId);
        when(membership.getUser()).thenReturn(authorizedUser);
        when(authorizedUser.getId()).thenReturn(authorizedUserId);

        assertThrows(IllegalStateException.class, () ->
                notificationService.markAllCurrentUserNotificationsAsRead(organizationId)
        );

        verifyNoInteractions(notificationRepository);
    }

    @Test
    void markAllReadUsesAuthenticatedRecipientAndOrganizationAndReturnsUpdatedCount() {
        UUID organizationId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();
        authorize(organizationId, recipientId);
        when(notificationRepository.markAllUnreadAsRead(recipientId, organizationId))
                .thenReturn(12);

        NotificationMarkAllReadResponse response =
                notificationService.markAllCurrentUserNotificationsAsRead(organizationId);

        assertEquals(12L, response.updatedCount());
        verify(notificationRepository).markAllUnreadAsRead(recipientId, organizationId);
        verify(notificationRepository, never())
                .findAllByRecipient_IdAndOrganization_IdOrderByCreatedAtDescIdDesc(
                        any(),
                        any(),
                        any()
                );
        verify(notificationRepository, never())
                .findByIdAndRecipient_IdAndOrganization_Id(any(), any(), any());
        verify(notificationRepository, never())
                .countByRecipient_IdAndOrganization_IdAndReadAtIsNull(any(), any());
    }

    @Test
    void markAllReadReturnsZeroWhenRepositoryUpdatesNoRows() {
        UUID organizationId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();
        authorize(organizationId, recipientId);
        when(notificationRepository.markAllUnreadAsRead(recipientId, organizationId))
                .thenReturn(0);

        NotificationMarkAllReadResponse response =
                notificationService.markAllCurrentUserNotificationsAsRead(organizationId);

        assertEquals(0L, response.updatedCount());
        verify(notificationRepository).markAllUnreadAsRead(recipientId, organizationId);
    }

    private Membership authorize(UUID organizationId, UUID recipientId) {
        Membership membership = mock(Membership.class);
        User authorizedUser = mock(User.class);
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        )).thenReturn(membership);
        when(currentUserProvider.getCurrentUserId()).thenReturn(recipientId);
        when(membership.getUser()).thenReturn(authorizedUser);
        when(authorizedUser.getId()).thenReturn(recipientId);
        return membership;
    }

    private Notification stubNotification(
            UUID notificationId,
            UUID organizationId,
            UUID taskId,
            Instant createdAt,
            Instant readAt
    ) {
        Notification notification = mock(Notification.class);
        when(notification.getId()).thenReturn(notificationId);
        when(notification.getOrganizationId()).thenReturn(organizationId);
        when(notification.getTaskId()).thenReturn(taskId);
        when(notification.getNotificationType()).thenReturn(NotificationType.TASK_ASSIGNED);
        when(notification.getCreatedAt()).thenReturn(createdAt);
        when(notification.getReadAt()).thenReturn(readAt);
        return notification;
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

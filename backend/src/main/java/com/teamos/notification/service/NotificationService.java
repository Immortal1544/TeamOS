package com.teamos.notification.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.membership.service.MembershipService;
import com.teamos.membership.service.OrganizationPermission;
import com.teamos.notification.dto.NotificationMarkAllReadResponse;
import com.teamos.notification.dto.NotificationPageResponse;
import com.teamos.notification.dto.NotificationResponse;
import com.teamos.notification.dto.NotificationUnreadCountResponse;
import com.teamos.notification.entity.Notification;
import com.teamos.notification.entity.NotificationType;
import com.teamos.notification.event.NotificationCreatedEvent;
import com.teamos.notification.exception.InvalidNotificationPaginationException;
import com.teamos.notification.repository.NotificationRepository;
import com.teamos.organization.entity.Organization;
import com.teamos.security.CurrentUserProvider;
import com.teamos.task.entity.Task;
import com.teamos.task.repository.TaskRepository;
import com.teamos.user.entity.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class NotificationService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;

    private static final Set<NotificationType> SUPPORTED_TYPES = Set.of(
            NotificationType.TASK_ASSIGNED,
            NotificationType.TASK_REASSIGNED
    );

    private final NotificationRepository notificationRepository;
    private final MembershipService membershipService;
    private final TaskRepository taskRepository;
    private final MembershipAuthorizationService authorizationService;
    private final CurrentUserProvider currentUserProvider;
    private final ApplicationEventPublisher eventPublisher;

    public NotificationService(
            NotificationRepository notificationRepository,
            MembershipService membershipService,
            TaskRepository taskRepository,
            MembershipAuthorizationService authorizationService,
            CurrentUserProvider currentUserProvider,
            ApplicationEventPublisher eventPublisher
    ) {
        this.notificationRepository = notificationRepository;
        this.membershipService = membershipService;
        this.taskRepository = taskRepository;
        this.authorizationService = authorizationService;
        this.currentUserProvider = currentUserProvider;
        this.eventPublisher = eventPublisher;
    }

    @Transactional(readOnly = true)
    public NotificationPageResponse findCurrentUserNotifications(
            UUID organizationId,
            int page,
            int size
    ) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new InvalidNotificationPaginationException();
        }

        Membership membership = authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        );
        UUID recipientId = Objects.requireNonNull(
                currentUserProvider.getCurrentUserId(),
                "Authenticated user ID must not be null"
        );
        if (!recipientId.equals(membership.getUser().getId())) {
            throw new IllegalStateException(
                    "Authenticated actor does not match authorized membership"
            );
        }

        Page<Notification> notifications = notificationRepository
                .findAllByRecipient_IdAndOrganization_IdOrderByCreatedAtDescIdDesc(
                        recipientId,
                        organizationId,
                        PageRequest.of(page, size)
                );
        List<NotificationResponse> items = notifications.getContent().stream()
                .map(NotificationService::toResponse)
                .toList();
        return new NotificationPageResponse(
                items,
                notifications.getNumber(),
                notifications.getSize(),
                notifications.getTotalElements(),
                notifications.getTotalPages(),
                notifications.hasNext(),
                notifications.hasPrevious()
        );
    }

    @Transactional(readOnly = true)
    public NotificationUnreadCountResponse countCurrentUserUnreadNotifications(
            UUID organizationId
    ) {
        Membership membership = authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        );
        UUID recipientId = Objects.requireNonNull(
                currentUserProvider.getCurrentUserId(),
                "Authenticated user ID must not be null"
        );
        if (!recipientId.equals(membership.getUser().getId())) {
            throw new IllegalStateException(
                    "Authenticated actor does not match authorized membership"
            );
        }

        return new NotificationUnreadCountResponse(
                notificationRepository.countByRecipient_IdAndOrganization_IdAndReadAtIsNull(
                        recipientId,
                        organizationId
                )
        );
    }

    @Transactional
    public NotificationResponse markCurrentUserNotificationAsRead(
            UUID organizationId,
            UUID notificationId
    ) {
        Membership membership = authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        );
        UUID recipientId = Objects.requireNonNull(
                currentUserProvider.getCurrentUserId(),
                "Authenticated user ID must not be null"
        );
        if (!recipientId.equals(membership.getUser().getId())) {
            throw new IllegalStateException(
                    "Authenticated actor does not match authorized membership"
            );
        }

        notificationRepository.markAsReadIfUnread(
                notificationId,
                recipientId,
                organizationId
        );
        Notification notification = notificationRepository
                .findByIdAndRecipient_IdAndOrganization_Id(
                        notificationId,
                        recipientId,
                        organizationId
                )
                .orElseThrow(TenantResourceNotFoundException::new);
        return toResponse(notification);
    }

    @Transactional
    public NotificationMarkAllReadResponse markAllCurrentUserNotificationsAsRead(
            UUID organizationId
    ) {
        Membership membership = authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        );
        UUID recipientId = Objects.requireNonNull(
                currentUserProvider.getCurrentUserId(),
                "Authenticated user ID must not be null"
        );
        if (!recipientId.equals(membership.getUser().getId())) {
            throw new IllegalStateException(
                    "Authenticated actor does not match authorized membership"
            );
        }

        return new NotificationMarkAllReadResponse(
                notificationRepository.markAllUnreadAsRead(recipientId, organizationId)
        );
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void createNotification(
            UUID organizationId,
            UUID taskId,
            UUID recipientUserId,
            NotificationType notificationType
    ) {
        if (organizationId == null || taskId == null || recipientUserId == null) {
            throw new IllegalArgumentException(
                    "Organization, task and recipient IDs are required"
            );
        }
        if (notificationType == null || !SUPPORTED_TYPES.contains(notificationType)) {
            throw new IllegalArgumentException("Notification type is not supported");
        }

        User recipient = membershipService.requireActiveMembershipForUser(
                recipientUserId,
                organizationId
        );
        Task task = taskRepository.findById(taskId)
                .orElseThrow(TenantResourceNotFoundException::new);
        Organization taskOrganization = task.getProject().getWorkspace().getOrganization();
        if (!organizationId.equals(taskOrganization.getId())) {
            throw new TenantResourceNotFoundException();
        }

        Notification notification = notificationRepository.save(Notification.create(
                recipient,
                taskOrganization,
                task,
                notificationType
        ));
        eventPublisher.publishEvent(new NotificationCreatedEvent(
                notification.getId(),
                taskOrganization.getId(),
                recipient.getId()
        ));
    }

    private static NotificationResponse toResponse(Notification notification) {
        return new NotificationResponse(
                notification.getId(),
                notification.getOrganizationId(),
                notification.getTaskId(),
                notification.getNotificationType(),
                notification.getCreatedAt(),
                notification.getReadAt()
        );
    }
}
